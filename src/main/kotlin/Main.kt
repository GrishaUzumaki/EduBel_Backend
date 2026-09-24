package org.example // Оставь первую строчку как у тебя, если пакет называется иначе

import io.ktor.server.application.*
import io.ktor.server.engine.*
import io.ktor.server.netty.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.selectAll
// Также убедитесь, что импортирована ваша таблица UsersTable, например:
// import path.to.your.tables.UsersTable

import org.jetbrains.exposed.sql.Table
import io.ktor.serialization.gson.*
import io.ktor.server.plugins.contentnegotiation.*


// Это Kotlin-копия твоей таблицы users из PostgreSQL
object UsersTable : Table("users") {
    val email = varchar("email", 255)
    val name = varchar("name", 255)
    val surname = varchar("surname", 255)
    val role = varchar("global_role", 50)
}

fun main() {
    // 1. Подключаемся к базе данных PostgreSQL через Exposed
    Database.connect(
        url = "jdbc:postgresql://localhost:5432/EduBel.Kurs", // Укажи точное имя твоей БД вместо edubel_kurs
        driver = "org.postgresql.Driver",
        user = "postgres", // Твой логин в PostgreSQL (обычно postgres)
        password = "258525" // Обязательно впиши свой пароль
    )

    // 2. Поднимаем Ktor сервер на порту 8080
    embeddedServer(Netty, port = 8080, host = "0.0.0.0") {

        install(ContentNegotiation) {
            gson {
                setPrettyPrinting()
            }
        }

        routing {
            // Тестовый эндпоинт, который мы будем дергать из Android http://localhost:8080/api/status
            get("/api/status") {
                call.respondText("Сервер EduBel работает! Подключение к БД активно.")
            }
            get("/api/users") {
                // Любые запросы к БД в Exposed должны быть внутри transaction { }
                val usersList = transaction {
                    UsersTable.selectAll().map {
                        // Собираем данные каждого пользователя в удобный словарь
                        mapOf(
                            "email" to it[UsersTable.email],
                            "fullName" to "${it[UsersTable.name]} ${it[UsersTable.surname]}",
                            "role" to it[UsersTable.role]
                        )
                    }
                }
                // Отправляем собранный список в Android (он сам конвертируется в JSON)
                call.respond(usersList)
            }
        }
    }.start(wait = true)
}