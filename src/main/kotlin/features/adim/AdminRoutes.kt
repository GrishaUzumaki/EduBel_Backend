package features.admin

import features.users.GlobalRole
import features.users.UsersTable
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.UUID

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

                        // В. Повышаем роль самого юзера
                        UsersTable.update({ UsersTable.id eq targetUserId }) {
                            it[globalRole] = GlobalRole.valueOf(requestedRoleString)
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
    }

}