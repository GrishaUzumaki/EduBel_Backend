package features.auth

import features.users.GlobalRole
import features.users.UsersTable
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.update
import org.jetbrains.exposed.sql.select
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.UUID

fun Application.authRoutes() {
    routing {

        post("/api/auth/request-role") {
            // 1. Принимаем JSON с ID юзера и ролью, которую он хочет
            val request = call.receive<RoleRequestPayload>()

            // 2. Открываем транзакцию и закидываем заявку в таблицу
            val requestId = transaction {
                RoleRequestsTable.insert {
                    it[userId] = UUID.fromString(request.userId)
                    it[requestedRole] = request.requestedRole
                    // status по умолчанию станет 'pending'
                    // inviteCodeId пока null, так как код еще не сгенерирован
                } get RoleRequestsTable.id
            }

            // 3. Отвечаем Android-у, что всё супер
            call.respond(HttpStatusCode.Created, mapOf(
                "message" to "Заявка успешно отправлена в очередь модерации!",
                "requestId" to requestId.toString(),
                "status" to "pending"
            ))
        }

        post("/api/auth/approve-role") {
            val payload = call.receive<ApproveRolePayload>()

            transaction {
                val requestUuid = UUID.fromString(payload.requestId)
                val adminUuid = UUID.fromString(payload.superAdminId)

                // 1. Находим заявку в базе, чтобы узнать, кто ее отправлял и какую роль просил
                val roleRequest = RoleRequestsTable.select { RoleRequestsTable.id eq requestUuid }.singleOrNull()

                if (roleRequest != null) {
                    val targetUserId = roleRequest[RoleRequestsTable.userId]
                    val requestedRole = roleRequest[RoleRequestsTable.requestedRole]

                    // 2. Генерируем красивый системный инвайт-код (например, EDU-8A7B9C)
                    val generatedCode = "EDU-" + UUID.randomUUID().toString().take(6).uppercase()

                    // 3. Создаем этот код в базе (Сразу со статусом 'used')
                    val newCodeId = AdminCodesTable.insert {
                        it[codeString] = generatedCode
                        it[status] = "used"
                        it[createdBy] = adminUuid
                        it[usedBy] = targetUserId
                    } get AdminCodesTable.id

                    // 4. Повышаем роль самого юзера в таблице Users
                    UsersTable.update({ UsersTable.id eq targetUserId }) {
                        it[globalRole] = GlobalRole.valueOf(requestedRole)
                    }

                    // 5. Закрываем саму заявку (Одобрена) и привязываем сгенерированный код
                    RoleRequestsTable.update({ RoleRequestsTable.id eq requestUuid }) {
                        it[status] = "approved"
                        it[inviteCodeId] = newCodeId
                    }
                }
            }

            call.respond(HttpStatusCode.OK, mapOf(
                "message" to "Заявка одобрена, права успешно выданы!",
                "status" to "success"
            ))
        }

        post("/api/login") {
            // 1. Принимаем email и пароль от Android
            val credentials = call.receive<LoginRequest>()

            // 2. Ищем пользователя в базе (используем транзакцию Exposed)
            val userRow = transaction {
                // Убедись, что объект таблицы называется UsersTable (или замени на свое название)
                UsersTable.select { UsersTable.email eq credentials.email }.singleOrNull()
            }

            // 3. Обрабатываем логику авторизации
            if (userRow != null) {
                val dbPasswordHash = userRow[UsersTable.passwordHash]

                // Сверяем пароль
                if (credentials.password == dbPasswordHash) {
                    val userRole = userRow[UsersTable.globalRole].toString()

                    // Авторизация успешна -> Отдаем 200 OK и данные
                    call.respond(
                        status = HttpStatusCode.OK,
                        message = LoginResponse(token = "test_token_123", role = userRole)
                    )
                } else {
                    // Пользователь найден, но пароль не тот
                    call.respond(
                        status = HttpStatusCode.Unauthorized,
                        message = mapOf("error" to "Неверный пароль")
                    )
                }
            } else {
                // Такого email нет в базе
                call.respond(
                    status = HttpStatusCode.Unauthorized,
                    message = mapOf("error" to "Пользователь с таким email не найден")
                )
            }
        }

        post("/api/auth/register") {
            val request = call.receive<RegisterRequest>()

            transaction {
                // 1. Пытаемся найти ID города по его названию (например, "Минск")
                // Убедись, что объект твоей таблицы городов называется CitiesTable
                val dbCityId = CitiesTable.select { CitiesTable.name eq request.city }
                    .singleOrNull()?.get(CitiesTable.id)

                // 2. Сохраняем пользователя
                UsersTable.insert {
                    it[email] = request.email
                    it[passwordHash] = request.password
                    it[name] = request.name
                    it[surname] = request.surname
                    it[patronymic] = request.patronymic
                    it[phone] = request.phone
                    it[position] = request.position
                    // Вот здесь передаем объект Enum, а не строку!
                    it[globalRole] = GlobalRole.user

                    // 3. Если город найден в базе — привязываем его
                    if (dbCityId != null) {
                        it[cityId] = dbCityId
                    }
                }
            }

            call.respond(HttpStatusCode.OK, mapOf("message" to "Аккаунт успешно создан!"))
        }

    }


}