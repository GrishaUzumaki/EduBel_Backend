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

    }
}