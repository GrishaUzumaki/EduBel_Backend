package features.auth

import features.admin.RequestStatus
import features.users.GlobalRole
import features.users.UsersTable
import features.admin.RoleRequestsTable
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.select
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.UUID

fun Application.authRoutes() {
    routing {

        post("/api/auth/request-role") {
            val request = call.receive<RoleRequestPayload>()

            val requestId = transaction {
                RoleRequestsTable.insert {
                    it[userId] = UUID.fromString(request.userId)
                    it[requestedRole] = request.requestedRole

                    if (!request.organizationId.isNullOrBlank()) {
                        it[organizationId] = UUID.fromString(request.organizationId)
                    }

                } get RoleRequestsTable.id
            }

            call.respond(HttpStatusCode.Created, mapOf(
                "message" to "Заявка успешно отправлена в очередь модерации!",
                "requestId" to requestId.toString(),
                "status" to "pending"
            ))
        }

        post("/api/login") {
            val credentials = call.receive<LoginRequest>()

            val userRow = transaction {
                UsersTable.select { UsersTable.email eq credentials.email }.singleOrNull()

            }

            if (userRow != null) {
                val dbPasswordHash = userRow[UsersTable.passwordHash]

                if (credentials.password == dbPasswordHash) {
                    val userRole = userRow[UsersTable.globalRole].toString()
                    val userId = userRow[UsersTable.id]
                    val currentUiMode = userRow[UsersTable.uiMode].toString()

                    // МАГИЯ: Ищем статус последней заявки этого юзера
                    // Проверяем заявки ТОЛЬКО если юзер еще не получил базовую роль
                    val requestStatus = if (currentUiMode == "student") {
                        transaction {
                            RoleRequestsTable
                                .select { RoleRequestsTable.userId eq userId }
                                .firstOrNull()?.get(RoleRequestsTable.status)?.toString()
                        }
                    } else null

                    val orgData = transaction {
                        (features.organizations.OrganizationMembersTable innerJoin features.organizations.OrganizationsTable)
                            .select { features.organizations.OrganizationMembersTable.userId eq userId }
                            .firstOrNull() // <--- ИЗМЕНИТЬ ЗДЕСЬ
                    }
                    val userOrgId = orgData?.get(features.organizations.OrganizationsTable.id)?.toString()
                    val userOrgName = orgData?.get(features.organizations.OrganizationsTable.name)
                    val userName = userRow[UsersTable.name]
                    val userSurname = userRow[UsersTable.surname]

                    call.respond(
                        status = HttpStatusCode.OK,
                        message = LoginResponse(
                            token = "test_token_123",
                            userId = userId.toString(),
                            role = userRole,
                            uiMode = currentUiMode,
                            requestStatus = requestStatus, // Передаем статус в Android
                            organizationId = userOrgId,
                            organizationName = userOrgName,
                            name = userName,
                            surname = userSurname
                        )
                    )
                } else {
                    call.respond(
                        status = HttpStatusCode.Unauthorized,
                        message = mapOf("error" to "Неверный пароль")
                    )
                }
            } else {
                call.respond(
                    status = HttpStatusCode.Unauthorized,
                    message = mapOf("error" to "Пользователь с таким email не найден")
                )
            }
        }

        post("/api/auth/register") {
            val request = call.receive<RegisterRequest>()

            // 1. ПРОВЕРКА НА ДУБЛИКАТ EMAIL
            val userExists = transaction {
                UsersTable.select { UsersTable.email eq request.email }.count() > 0
            }

            if (userExists) {
                call.respond(
                    status = HttpStatusCode.Conflict,
                    message = mapOf("error" to "Пользователь с таким email уже существует!")
                )
                return@post
            }

            // 2. СОЗДАЕМ ЮЗЕРА И ВЫТАСКИВАЕМ ЕГО НОВЫЙ ID
            // 2. Генерируем ID прямо в коде (самый надежный способ)
            val generatedUserId = UUID.randomUUID()


            transaction {
                // === МАГИЯ: ИЩЕМ ИЛИ СОЗДАЕМ ГОРОД ===
                var resolvedCityId: UUID? = null

                if (request.cityName.isNotBlank() && request.regionName.isNotBlank()) {
                    // 1. Пытаемся найти город в базе
                    val existingCity = CitiesTable.select {
                        (CitiesTable.name eq request.cityName) and (CitiesTable.region eq request.regionName)
                    }.singleOrNull()

                    if (existingCity != null) {
                        // Город найден! Берем его ID
                        resolvedCityId = existingCity[CitiesTable.id]
                    } else {
                        // 2. Города нет! Создаем новую запись в таблице cities
                        resolvedCityId = UUID.randomUUID()
                        CitiesTable.insert {
                            it[id] = resolvedCityId
                            it[name] = request.cityName
                            it[region] = request.regionName
                        }
                    }
                }


                UsersTable.insert {
                    it[UsersTable.id] = generatedUserId
                    it[email] = request.email
                    it[passwordHash] = request.password
                    it[name] = request.name
                    it[surname] = request.surname
                    it[patronymic] = request.patronymic
                    it[phone] = request.phone
                    it[position] = request.position
                    it[globalRole] = GlobalRole.user
                    it[uiMode] = request.uiMode

                    // ДОБАВЛЕНО: Сохраняем город, если он передан
                    if (resolvedCityId != null) {
                        it[cityId] = resolvedCityId
                    }

                }

                // 2. ЕСЛИ ЭТО АДМИН - СРАЗУ СОЗДАЕМ ЗАЯВКУ!
//                if (request.uiMode == "local_admin") {
//                    RoleRequestsTable.insert {
//                        it[userId] = generatedUserId
//                        it[requestedRole] = "local_admin"
//                        // Убедись, что RequestStatus.pending соответствует твоему ENUM
//                        it[status] = RequestStatus.pending
//                    }
//                }
            }

            // 3. ОТПРАВЛЯЕМ НАШ ID В ANDROID
            call.respond(HttpStatusCode.OK, mapOf(
                "message" to "Аккаунт успешно создан!",
                "userId" to generatedUserId.toString()
            ))

        }

        get("/api/auth/check-code") {
            val email = call.request.queryParameters["email"]

            if (email == null) {
                call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Email не передан"))
                return@get
            }

            val resultData = transaction {
                val user = UsersTable.select { UsersTable.email eq email }.singleOrNull()
                if (user != null) {
                    val userId = user[UsersTable.id]

                    // Ищем заявку юзера без привязки к конкретному статусу
                    val request = RoleRequestsTable.select { RoleRequestsTable.userId eq userId }.singleOrNull()

                    if (request != null) {
                        val status = request[RoleRequestsTable.status].toString()
                        var codeString = ""

                        // Если одобрено — достаем сам код
                        if (status == "approved") {
                            val codeId = request[RoleRequestsTable.inviteCodeId]
                            if (codeId != null) {
                                codeString = features.admin.AdminCodesTable.select { features.admin.AdminCodesTable.id eq codeId }
                                    .singleOrNull()?.get(features.admin.AdminCodesTable.codeString) ?: ""
                            }
                        }

                        // Возвращаем и статус, и код (если есть)
                        mapOf("status" to status, "code" to codeString)
                    } else null
                } else null
            }

            if (resultData != null) {
                call.respond(HttpStatusCode.OK, resultData)
            } else {
                call.respond(HttpStatusCode.NotFound, mapOf("message" to "Заявки нет"))
            }
        }
    }
}