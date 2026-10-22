package features.admin

import features.users.GlobalRole
import features.users.UsersTable
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.request.receive
import io.ktor.server.response.*
import io.ktor.server.routing.*
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.UUID
import kotlin.collections.mapOf

fun Application.adminRoutes() {
    routing {

        route("/api/admin/requests") {

            // 1. ПОЛУЧИТЬ СПИСОК ВСЕХ АКТИВНЫХ ЗАЯВОК (Для Android)
            get {
                val pendingRequests = transaction {
                    // Объединяем таблицу заявок с юзерами, чтобы достать ФИО и email
                    (RoleRequestsTable innerJoin UsersTable)
                        .select { RoleRequestsTable.status eq RequestStatus.pending }
                        .map { row ->
                            // Формируем инициалы и ФИО (как в твоем Android адаптере)
                            val name = "${row[UsersTable.surname]} ${row[UsersTable.name]}"

                            RoleRequestResponse(
                                id = row[RoleRequestsTable.id].toString(),
                                userName = name.trim(),
                                userEmail = row[UsersTable.email],
                                userPosition = row[UsersTable.position],
                                requestedRole = row[RoleRequestsTable.requestedRole]
                            )
                        }
                }
                call.respond(HttpStatusCode.OK, pendingRequests)
            }

            // 2. ОДОБРИТЬ ЗАЯВКУ (С кнопкой "Выдать код")
            post("/{id}/approve") {
                val requestId = UUID.fromString(call.parameters["id"])

                // В будущем здесь будет ID админа из JWT-токена. Пока ставим заглушку твоего супер-админа.
                val superAdminId = UUID.fromString("33333333-3333-3333-3333-333333333333")

                transaction {
                    // Находим саму заявку
                    val roleRequest = RoleRequestsTable.select { RoleRequestsTable.id eq requestId }.singleOrNull()

                    if (roleRequest != null) {
                        val targetUserId = roleRequest[RoleRequestsTable.userId]
                        val requestedRoleString = roleRequest[RoleRequestsTable.requestedRole]

                        // А. Генерируем красивый код[cite: 18]
                        val generatedCode = "EDU-" + UUID.randomUUID().toString().take(6).uppercase()

                        // Б. Создаем этот код в базе сразу со статусом 'used'
                        val newCodeId = AdminCodesTable.insert {
                            it[codeString] = generatedCode
                            it[codeStatus] = CodeStatus.used
                            it[createdBy] = superAdminId
                            it[usedBy] = targetUserId
                        }[AdminCodesTable.id] // <--- Достаем чистый UUID вот так

                        // В. Повышаем роль самого юзера и заодно фиксируем его интерфейс
                        UsersTable.update({ UsersTable.id eq targetUserId }) {
                            if (requestedRoleString == "admin_level_2") {
                                // Это Глобальный админ
                                it[globalRole] = GlobalRole.admin_level_2
                                it[uiMode] = "global_admin"
                            } else if (requestedRoleString == "local_admin") {
                                // Это Локальный админ. Юридически он остается user,
                                // но мы включаем ему админский UI
                                it[globalRole] = GlobalRole.user
                                it[uiMode] = "local_admin"
                            }
                        }

                        // Г. Закрываем заявку и привязываем сгенерированный код
                        RoleRequestsTable.update({ RoleRequestsTable.id eq requestId }) {
                            it[status] = RequestStatus.approved
                            it[inviteCodeId] = newCodeId // <--- Здесь убрали .value
                        }
                    }
                }
                call.respond(HttpStatusCode.OK, mapOf("message" to "Заявка успешно одобрена, код выдан"))
            }

            // 3. ОТКЛОНИТЬ ЗАЯВКУ
            post("/{id}/reject") {
                val requestId = UUID.fromString(call.parameters["id"])

                transaction {
                    RoleRequestsTable.update({ RoleRequestsTable.id eq requestId }) {
                        it[status] = RequestStatus.rejected
                    }
                }
                call.respond(HttpStatusCode.OK, mapOf("message" to "Заявка отклонена"))
            }
        }

        route("/api/admin/codes") {// ИСТОРИЯ ИНВАЙТ-КОДОВ
            get("/history") {
                val history = transaction {
                    // Так как мы ссылаемся на UsersTable дважды, нам нужны "псевдонимы" (алиасы)
                    val senderAlias = UsersTable.alias("sender_user")
                    val receiverAlias = UsersTable.alias("receiver_user")

                    AdminCodesTable
                        .innerJoin(senderAlias, { AdminCodesTable.createdBy }, { senderAlias[UsersTable.id] })
                        .leftJoin(receiverAlias, { AdminCodesTable.usedBy }, { receiverAlias[UsersTable.id] })
                        .selectAll()
                        .orderBy(AdminCodesTable.createdAt to SortOrder.DESC) // Самые новые сверху
                        .map { row ->
                            // Собираем ФИО отправителя (Супер-админа)
                            val senderName =
                                "${row[senderAlias[UsersTable.surname]]} ${row[senderAlias[UsersTable.name]]}".trim()

                            // Собираем ФИО получателя (если код уже использовали)
                            val receiverName = row[receiverAlias[UsersTable.id]]?.let {
                                "${row[receiverAlias[UsersTable.surname]]} ${row[receiverAlias[UsersTable.name]]}".trim()
                            }

                            // Форматируем дату (в реальном проекте используй DateTimeFormatter)
                            val rawDate = row[AdminCodesTable.createdAt].toString()

                            InviteCodeHistoryResponse(
                                code = row[AdminCodesTable.codeString],
                                status = row[AdminCodesTable.codeStatus].name,
                                senderName = senderName,
                                receiverName = receiverName,
                                createdAt = rawDate
                            )
                        }
                }
                call.respond(HttpStatusCode.OK, history)
            }
        }

        // Получение списка всех пользователей для панели Супер-Админа
        get("/api/admin/users") {
            val usersList = org.jetbrains.exposed.sql.transactions.transaction {
                features.users.UsersTable.selectAll().map { row ->
                    mapOf(
                        "id" to row[features.users.UsersTable.id].toString(),
                        "firstName" to row[features.users.UsersTable.name],
                        "lastName" to row[features.users.UsersTable.surname],
                        "email" to row[features.users.UsersTable.email],
                        "role" to row[features.users.UsersTable.globalRole].toString(),
                        "uiMode" to row[features.users.UsersTable.uiMode]
                        // Если в таблице UsersTable есть должность (position), раскомментируй строку ниже:
                        // "position" to (row[features.users.UsersTable.position] ?: "Не указана")
                    )
                }
            }
            call.respond(io.ktor.http.HttpStatusCode.OK, usersList)
        }
        // Создание нового пользователя из панели Супер-Админа
        // Создание нового пользователя из панели Супер-Админа

        post("/api/admin/users") {
            // 1. Принимаем данные, используя созданную модель
            val request = call.receive<features.admin.CreateUserRequest>()

            // 2. Генерируем уникальный ID для нового пользователя
            val newUserId = java.util.UUID.randomUUID()

            org.jetbrains.exposed.sql.transactions.transaction {
                // 3. Используем обычный insert вместо insertAndGetId
                features.users.UsersTable.insert {
                    it[id] = newUserId
                    it[name] = request.firstName
                    it[surname] = request.lastName
                    it[email] = request.email
                    it[passwordHash] = "hash123" // Пока генерируем пустой пароль
                    it[position] = ""
                    it[uiMode] = request.uiMode

                    // Если захочешь сразу сохранять роль:
                    // it[globalRole] = features.users.GlobalRole.valueOf(request.role ?: "USER")
                }
            }

            call.respond(
                io.ktor.http.HttpStatusCode.Created,
                mapOf("id" to newUserId.toString(), "message" to "User created")
            )
        }

        // 1. ОБНОВЛЕНИЕ ДАННЫХ ПОЛЬЗОВАТЕЛЯ (PUT)
        // 1. ОБНОВЛЕНИЕ ДАННЫХ ПОЛЬЗОВАТЕЛЯ (PUT)
        put("/api/admin/users/{id}") {
            val userIdStr = call.parameters["id"]
            if (userIdStr == null) {
                call.respond(io.ktor.http.HttpStatusCode.BadRequest, mapOf("error" to "ID не передан"))
                return@put
            }

            val request = call.receive<features.admin.UpdateUserRequest>()
            val userId = java.util.UUID.fromString(userIdStr)

            org.jetbrains.exposed.sql.transactions.transaction {
                // Обновляем запись по UUID
                features.users.UsersTable.update({ features.users.UsersTable.id eq userId }) {
                    it[name] = request.firstName
                    it[surname] = request.lastName
                    it[email] = request.email

                    // === УМНАЯ ЛОГИКА РОЛЕЙ ===
                    if (!request.role.isNullOrBlank()) {
                        val newRole = request.role

                        if (newRole == "admin_level_2" || newRole == "super_admin") {
                            it[globalRole] = features.users.GlobalRole.valueOf(newRole)
                            it[uiMode] = newRole
                        } else {
                            // Local Admin, Teacher, Student
                            it[globalRole] = features.users.GlobalRole.user
                            it[uiMode] = newRole
                        }
                    }
                }
            }

            call.respond(io.ktor.http.HttpStatusCode.OK, mapOf("message" to "Пользователь успешно обновлен"))
        }

        // 2. УДАЛЕНИЕ ПОЛЬЗОВАТЕЛЯ (DELETE)
        delete("/api/admin/users/{id}") {
            val userIdStr = call.parameters["id"]
            if (userIdStr == null) {
                call.respond(io.ktor.http.HttpStatusCode.BadRequest, mapOf("error" to "ID не передан"))
                return@delete
            }

            val userId = java.util.UUID.fromString(userIdStr)

            org.jetbrains.exposed.sql.transactions.transaction {
                // Удаляем юзера
                features.users.UsersTable.deleteWhere { features.users.UsersTable.id eq userId }
            }

            call.respond(io.ktor.http.HttpStatusCode.OK, mapOf("message" to "Пользователь удален"))
        }

    }

}