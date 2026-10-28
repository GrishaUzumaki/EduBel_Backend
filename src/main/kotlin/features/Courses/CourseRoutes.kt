package features.courses

import features.users.UsersTable
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.transactions.transaction
import java.time.LocalDate
import java.util.UUID

fun Application.courseRoutes() {
    routing {
        route("/api/organizations/{orgId}/courses") {

            // 1. ПОЛУЧИТЬ ПОСЛЕДНИЕ КУРСЫ (Для дашборда локального админа)
            get {
                val orgId = UUID.fromString(call.parameters["orgId"])

                val coursesList = transaction {
                    // Джойним с таблицей юзеров, чтобы получить имя преподавателя
                    (CoursesTable leftJoin UsersTable)
                        .select { CoursesTable.organizationId eq orgId }
                        .orderBy(CoursesTable.createdAt to SortOrder.DESC)
                        .limit(10) // Берем только последние для горизонтального списка
                        .map { row ->
                            val teacherName = row[UsersTable.id]?.let {
                                "${row[UsersTable.name]} ${row[UsersTable.surname]?.take(1)}."
                            }

                            CourseResponse(
                                id = row[CoursesTable.id].toString(),
                                title = row[CoursesTable.title],
                                categoryName = row[CoursesTable.description] ?: "Базовый", // Заглушка, позже привяжешь CategoriesTable
                                teacherName = teacherName ?: "Не назначен",
                                studentsCount = 0, // Заглушка, позже сделаем COUNT из enrollments
                                startDate = row[CoursesTable.startDate]?.toString(),
                                endDate = row[CoursesTable.endDate]?.toString(),
                                coverUrl = row[CoursesTable.coverUrl]
                            )
                        }
                }
                call.respond(HttpStatusCode.OK, coursesList)
            }

            // 2. СОЗДАТЬ КАРКАС КУРСА (Кнопка "Создать курс" у локального админа)
            post {
                val orgId = UUID.fromString(call.parameters["orgId"])
                val request = call.receive<CreateCourseRequest>()

                val newCourseId = transaction {
                    CoursesTable.insert {
                        it[title] = request.title
                        it[description] = request.description
                        it[organizationId] = orgId

                        // Безопасный парсинг UUID преподавателя
                        if (!request.teacherId.isNullOrBlank()) {
                            it[teacherId] = UUID.fromString(request.teacherId)
                        }

                        // Парсинг дат (если переданы)
                        if (!request.startDate.isNullOrBlank()) {
                            it[startDate] = java.time.LocalDateTime.parse(request.startDate)
                        }
                        if (!request.endDate.isNullOrBlank()) {
                            it[endDate] = java.time.LocalDateTime.parse(request.endDate)
                        }
                    }[CoursesTable.id]
                }

                call.respond(HttpStatusCode.Created, mapOf(
                    "message" to "Каркас курса успешно создан",
                    "courseId" to newCourseId.toString()
                ))
            }

            put("/{courseId}") {
                val courseId = java.util.UUID.fromString(call.parameters["courseId"])
                val request = call.receive<CreateCourseRequest>()

                transaction {
                    CoursesTable.update({ CoursesTable.id eq courseId }) {
                        it[title] = request.title
                        it[description] = request.description // Здесь лежит сложность
                        if (!request.teacherId.isNullOrBlank()) {
                            it[teacherId] = java.util.UUID.fromString(request.teacherId)
                        }
                        if (!request.startDate.isNullOrBlank()) {
                            it[startDate] = java.time.LocalDateTime.parse(request.startDate)
                        }
                        if (!request.endDate.isNullOrBlank()) {
                            it[endDate] = java.time.LocalDateTime.parse(request.endDate)
                        }
                    }
                }
                call.respond(io.ktor.http.HttpStatusCode.OK, mapOf("message" to "Курс успешно обновлен"))
            }

            delete("/{courseId}") {
                val courseId = java.util.UUID.fromString(call.parameters["courseId"])
                org.jetbrains.exposed.sql.transactions.transaction {
                    features.courses.CoursesTable.deleteWhere { features.courses.CoursesTable.id eq courseId }
                }
                call.respond(io.ktor.http.HttpStatusCode.OK, mapOf("message" to "Курс удален"))
            }

        }
    }
}