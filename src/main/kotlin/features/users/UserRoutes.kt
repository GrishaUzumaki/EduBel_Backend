package features.users

import io.ktor.server.application.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction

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
    }
}