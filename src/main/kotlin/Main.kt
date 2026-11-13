import features.admin.adminRoutes
import features.admin.moderationRoutes
import features.auth.authRoutes
import features.courses.courseRoutes
import features.organizations.organizationsRoutes
import features.schedules.scheduleRoutes
import features.students.studentRoutes
import features.users.userRoutes
import io.ktor.serialization.gson.*
import io.ktor.server.application.*
import io.ktor.server.engine.*
import io.ktor.server.netty.*
import io.ktor.server.plugins.contentnegotiation.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import org.jetbrains.exposed.sql.Database

fun main() {
    // 1. Подключаемся к PostgreSQL
    Database.connect(
        url = "jdbc:postgresql://localhost:5432/EduBel.Kurs",
        driver = "org.postgresql.Driver",
        user = "postgres",
        password = "258525"
    )

    // 2. Поднимаем сервер
    embeddedServer(factory = Netty, port = 8080, host = "0.0.0.0") {

        // Включаем JSON конвертер (Gson)
        install(ContentNegotiation) {
            gson {
                setPrettyPrinting()
            }
        }

        // Базовые системные маршруты
        routing {
            get("/api/status") {
                call.respondText("Сервер EduBel работает! Подключение к БД активно.")
            }
        }

        // Подключаем наши модули с фичами
        userRoutes() // маршрут (rout) к user
        authRoutes() // rout к регистр
        adminRoutes() // админские rout-ы
        organizationsRoutes() // rout-ы для организации
        moderationRoutes() // rout-ы с списком заявак
        courseRoutes() // rout-ы для курсов
        scheduleRoutes() // rout-ы для расписание
        studentRoutes() // rout-ы студента

    }.start(wait = true)

}