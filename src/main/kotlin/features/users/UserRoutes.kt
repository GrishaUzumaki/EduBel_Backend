package features.users

import io.ktor.http.HttpStatusCode
import io.ktor.server.application.*
import io.ktor.server.request.receive
import io.ktor.server.response.*
import io.ktor.server.routing.*
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import java.util.UUID

// Выносим маршруты (эндпоинты) для пользователей в отдельную функцию
fun Application.userRoutes() {
    routing {

        get("/api/users") {
            // Запрашиваем БД и мапим строки в наши красивые data class
            val usersList = transaction {
                UsersTable.selectAll().map { row ->
                    val patronymic = row[UsersTable.patronymic] ?: ""
                    val full = "${row[UsersTable.surname]} ${row[UsersTable.name]} $patronymic".trim()

                    UserResponse(
                        id = row[UsersTable.id].toString(),
                        email = row[UsersTable.email],
                        fullName = full,
                        position = row[UsersTable.position],
                        globalRole = row[UsersTable.globalRole].name,
                        uiMode = row[UsersTable.uiMode],
                        cityId = row[UsersTable.cityId]?.toString()
                    )
                }
            }
            call.respond(usersList)
        }

        // === НОВЫЙ РОУТ ДЛЯ ОБНОВЛЕНИЯ UI_MODE ===
        post("/api/users/{id}/ui-mode") {
            val userId = call.parameters["id"] ?: return@post call.respond(HttpStatusCode.BadRequest)
            val request = call.receive<Map<String, String>>()
            val newUiMode = request["uiMode"] ?: "student"

            transaction {
                // ИСПРАВЛЕНИЕ ЗДЕСЬ: используем UsersTable.uiMode вместо просто uiMode
                UsersTable.update({ UsersTable.id eq UUID.fromString(userId) }) {
                    it[UsersTable.uiMode] = newUiMode
                }
            }
            call.respond(HttpStatusCode.OK, mapOf("status" to "success"))
        }

        // ОБНОВЛЕНИЕ ПОЛЬЗОВАТЕЛЯ (То, что вызывает твой Android через PUT /api/admin/users/{id})
        put("/api/admin/users/{id}") {
            val userIdParam = call.parameters["id"]
            if (userIdParam == null) {
                call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Не передан ID пользователя"))
                return@put
            }

            // Создай класс UserUpdateRequest (или используй подходящий), чтобы распарсить JSON из Android
            val request = call.receive<UserUpdateRequest>()

            try {
                val userId = java.util.UUID.fromString(userIdParam)

                // Делаем UPDATE в БД через Exposed
                val updatedRowsCount = org.jetbrains.exposed.sql.transactions.transaction {
                    features.users.UsersTable.update({ features.users.UsersTable.id eq userId }) {
                        // Обновляем только те поля, которые пришли
                        if (!request.firstName.isNullOrBlank()) it[name] = request.firstName
                        if (!request.lastName.isNullOrBlank()) it[surname] = request.lastName
                        if (!request.email.isNullOrBlank()) it[email] = request.email

                        // === ИСПРАВЛЕННАЯ ЛОГИКА РОЛЕЙ ===
                        if (!request.role.isNullOrBlank()) {
                            val newRole = request.role

                            if (newRole == "admin_level_2" || newRole == "super_admin") {
                                // Это Глобальные админы
                                it[globalRole] = features.users.GlobalRole.valueOf(newRole)
                                it[uiMode] = newRole
                            } else {
                                // Это Local Admin, Преподаватель или Студент
                                // У них глобальная роль сбрасывается на обычного "user",
                                // а реальная должность пишется в uiMode
                                it[globalRole] = features.users.GlobalRole.user
                                it[uiMode] = newRole
                            }
                        }
                    }
                }

                if (updatedRowsCount > 0) {
                    call.respond(HttpStatusCode.OK, mapOf("message" to "Пользователь успешно обновлен"))
                } else {
                    call.respond(HttpStatusCode.NotFound, mapOf("error" to "Пользователь не найден"))
                }
            } catch (e: Exception) {
                // Если передали невалидный UUID или случилась ошибка БД
                call.respond(HttpStatusCode.InternalServerError, mapOf("error" to e.localizedMessage))
            }
        }

    }
}