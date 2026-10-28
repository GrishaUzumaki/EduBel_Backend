package features.admin

import features.organizations.LocalRole
import features.organizations.OrganizationMembersTable
import features.organizations.OrganizationsTable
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
                        .select {
                            (RoleRequestsTable.status eq RequestStatus.pending) and
                                    (RoleRequestsTable.organizationId.isNull())
                        }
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

        // Получение списка всех пользователей (с учетом прав доступа)
        get("/api/admin/users") {
            // Читаем, кто запрашивает список (по умолчанию считаем, что супер-админ)
            val viewerRole = call.request.queryParameters["viewerRole"] ?: "super_admin"

            val usersList = org.jetbrains.exposed.sql.transactions.transaction {
                features.users.UsersTable.selectAll().mapNotNull { row ->
                    val userGlobalRole = row[features.users.UsersTable.globalRole].name

                    // ЛОГИКА ДОСТУПА: Если смотрит Глобальный админ, скрываем от него Суперов и других Глобальных
                    if (viewerRole == "global_admin" && (userGlobalRole == "super_admin" || userGlobalRole == "admin_level_2")) {
                        return@mapNotNull null
                    }

                    mapOf(
                        "id" to row[features.users.UsersTable.id].toString(),
                        "firstName" to row[features.users.UsersTable.name],
                        "lastName" to row[features.users.UsersTable.surname],
                        "email" to row[features.users.UsersTable.email],
                        "role" to userGlobalRole,
                        "uiMode" to row[features.users.UsersTable.uiMode]
                    )
                }
            }
            call.respond(io.ktor.http.HttpStatusCode.OK, usersList)
        }
        // Создание нового пользователя из панели Супер-Админа

        post("/api/admin/users") {
            val request = call.receive<features.admin.CreateUserRequest>()
            val newUserId = java.util.UUID.randomUUID()

            org.jetbrains.exposed.sql.transactions.transaction {
                features.users.UsersTable.insert {
                    it[id] = newUserId
                    it[name] = request.firstName
                    it[surname] = request.lastName
                    it[email] = request.email
                    it[passwordHash] = "hash123"
                    it[position] = ""

                    // БЕРЕМ РОЛЬ ОТКУДА УГОДНО: если role пустое, смотрим в uiMode
                    val targetRole = if (!request.role.isNullOrBlank()) request.role else (request.uiMode ?: "student")

                    if (targetRole == "admin_level_2" || targetRole == "super_admin") {
                        it[globalRole] = features.users.GlobalRole.valueOf(targetRole)
                        it[uiMode] = targetRole
                    } else {
                        it[globalRole] = features.users.GlobalRole.user
                        it[uiMode] = targetRole
                    }
                }
            }

            call.respond(
                io.ktor.http.HttpStatusCode.Created,
                mapOf("id" to newUserId.toString(), "message" to "User created")
            )
        }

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

// === РОУТЫ ДЛЯ МОДЕРАЦИИ ===
fun Application.moderationRoutes() {
    routing {

        // 1. Получить все необработанные заявки в организации (статус pending)
        get("/api/requests/pending") {
            val pendingRequests = transaction {
                // Джойним сразу три таблицы, чтобы вытащить имя юзера и название организации
                (RoleRequestsTable innerJoin UsersTable innerJoin OrganizationsTable)
                    .select {
                        // Берем только "в ожидании" и те, где указана организация
                        (RoleRequestsTable.status eq RequestStatus.pending) and
                                (RoleRequestsTable.organizationId.isNotNull()) and
                                (RoleRequestsTable.requestedRole eq "local_admin")
                    }
                    .map { row ->
                        val name = row[UsersTable.name]
                        val surname = row[UsersTable.surname]

                        PendingRequestResponse(
                            requestId = row[RoleRequestsTable.id].toString(),
                            fullName = "$name $surname",
                            email = row[UsersTable.email],
                            position = row[UsersTable.position],
                            organizationName = row[OrganizationsTable.name],
                            requestedRole = row[RoleRequestsTable.requestedRole]
                        )
                    }
            }
            call.respond(HttpStatusCode.OK, pendingRequests)
        }

        // 2. ОДОБРИТЬ ЗАЯВКУ (Свайп вправо)
        patch("/api/requests/{id}/approve") {
            val reqId = UUID.fromString(call.parameters["id"])

            transaction {
                // Ищем саму заявку
                val requestRow = RoleRequestsTable.select { RoleRequestsTable.id eq reqId }.singleOrNull()
                if (requestRow != null) {
                    val uId = requestRow[RoleRequestsTable.userId]
                    val orgId = requestRow[RoleRequestsTable.organizationId]!!
                    val reqRole = requestRow[RoleRequestsTable.requestedRole]

                    val existingMember = features.organizations.OrganizationMembersTable.select {
                        (features.organizations.OrganizationMembersTable.userId eq uId) and
                                (features.organizations.OrganizationMembersTable.organizationId eq orgId)
                    }.singleOrNull()

                    if (existingMember == null) {
                        // Безопасная вставка, если юзера еще нет
                        features.organizations.OrganizationMembersTable.insertIgnore {
                            it[userId] = uId
                            it[organizationId] = orgId
                            it[orgRole] = LocalRole.valueOf(reqRole)
                        }
                    } else {
                        // Пользователь уже там есть — просто обновляем ему роль
                        features.organizations.OrganizationMembersTable.update({
                            (features.organizations.OrganizationMembersTable.userId eq uId) and
                                    (features.organizations.OrganizationMembersTable.organizationId eq orgId)
                        }) {
                            it[orgRole] = LocalRole.valueOf(reqRole)
                        }
                    }

                    // a) Меняем статус заявки на approved
                    RoleRequestsTable.update({ RoleRequestsTable.id eq reqId }) {
                        it[status] = RequestStatus.approved
                    }

                    // б) (Дублирующий insert удален отсюда)

                    // в) Если это локальный админ, меняем ему uiMode
                    if (reqRole == "local_admin") {
                        features.users.UsersTable.update({ features.users.UsersTable.id eq uId }) {
                            it[uiMode] = "local_admin"
                        }
                    }

                    features.organizations.OrganizationsTable.update({ features.organizations.OrganizationsTable.id eq orgId }) {
                        // РАСКОММЕНТИРУЙ НУЖНУЮ СТРОКУ (в зависимости от того, как описан статус в твоей OrganizationsTable):

                         //Вариант 1 (если статус это ENUM):
                         it[status] = features.organizations.OrgStatus.active

                        // Вариант 2 (если статус это строка):
                        // it[status] = "active"
                    }

                }
            }
            call.respond(HttpStatusCode.OK, mapOf("message" to "Заявка одобрена"))
        }

        // 3. ОТКЛОНИТЬ ЗАЯВКУ (Свайп влево)
        patch("/api/requests/{id}/reject") {
            val reqId = UUID.fromString(call.parameters["id"])

            transaction {
                RoleRequestsTable.update({ RoleRequestsTable.id eq reqId }) {
                    it[status] = RequestStatus.rejected
                }
            }
            call.respond(HttpStatusCode.OK, mapOf("message" to "Заявка отклонена"))
        }


    }
}