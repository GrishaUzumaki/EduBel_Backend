package features.schedules

import features.courses.CoursesTable
import features.users.UsersTable
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.*
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.*
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.transactions.transaction
import java.time.LocalDateTime
import java.util.UUID



fun Application.scheduleRoutes() {
    routing {
        route("/api/organizations/{orgId}/schedules") {

            // 1. ПОЛУЧИТЬ РАСПИСАНИЕ ОРГАНИЗАЦИИ
            get {
                val orgIdStr = call.parameters["orgId"] ?: return@get call.respond(HttpStatusCode.BadRequest)
                val orgUuid = UUID.fromString(orgIdStr)

                val schedules = transaction {
                    (SchedulesTable
                        .innerJoin(CoursesTable, { SchedulesTable.courseId }, { CoursesTable.id })
                        .leftJoin(UsersTable, { SchedulesTable.teacherId }, { UsersTable.id }))
                        .select { CoursesTable.organizationId eq orgUuid }
                        .map { row ->
                            val teacherName = if (row[SchedulesTable.teacherId] != null) {
                                "${row[UsersTable.name]} ${row[UsersTable.surname]}"
                            } else {
                                "Преподаватель не назначен"
                            }

                            ScheduleResponse(
                                id = row[SchedulesTable.id].toString(),
                                courseId = row[SchedulesTable.courseId].toString(),
                                courseTitle = row[CoursesTable.title],
                                teacherId = row[SchedulesTable.teacherId]?.toString(),
                                teacherName = teacherName,
                                lessonTitle = row[SchedulesTable.lessonTitle],
                                startTime = row[SchedulesTable.startTime].toString(),
                                endTime = row[SchedulesTable.endTime].toString(),
                                roomNumber = row[SchedulesTable.roomNumber] ?: "Онлайн"
                            )
                        }
                }
                call.respond(HttpStatusCode.OK, schedules)
            }

            // 2. ДОБАВИТЬ НОВОЕ ЗАНЯТИЕ
            post {
                val request = call.receive<ScheduleRequest>()
                val newId = UUID.randomUUID()

                transaction {
                    SchedulesTable.insert {
                        it[id] = newId
                        it[courseId] = UUID.fromString(request.courseId)
                        if (!request.teacherId.isNullOrBlank()) {
                            it[teacherId] = UUID.fromString(request.teacherId)
                        }
                        it[lessonTitle] = request.lessonTitle
                        it[startTime] = LocalDateTime.parse(request.startTime)
                        it[endTime] = LocalDateTime.parse(request.endTime)
                        it[roomNumber] = request.roomNumber
                    }
                }
                call.respond(HttpStatusCode.Created, mapOf("message" to "Мероприятие добавлено", "id" to newId.toString()))
            }

            // 4. ОБНОВИТЬ СУЩЕСТВУЮЩЕЕ ЗАНЯТИЕ (PUT)
            put("/{scheduleId}") {
                val scheduleIdStr = call.parameters["scheduleId"] ?: return@put call.respond(HttpStatusCode.BadRequest)
                val scheduleUuid = UUID.fromString(scheduleIdStr)

                val request = call.receive<ScheduleRequest>()

                transaction {
                    SchedulesTable.update({ SchedulesTable.id eq scheduleUuid }) {
                        it[courseId] = UUID.fromString(request.courseId)

                        // Обрабатываем преподавателя (может быть null)
                        if (!request.teacherId.isNullOrBlank()) {
                            it[teacherId] = UUID.fromString(request.teacherId)
                        } else {
                            it[teacherId] = null
                        }

                        it[lessonTitle] = request.lessonTitle
                        it[startTime] = LocalDateTime.parse(request.startTime)
                        it[endTime] = LocalDateTime.parse(request.endTime)
                        it[roomNumber] = request.roomNumber
                    }
                }
                call.respond(HttpStatusCode.OK, mapOf("message" to "Занятие успешно обновлено"))
            }

            // 3. УДАЛИТЬ ЗАНЯТИЕ
            delete("/{scheduleId}") {
                val scheduleIdStr = call.parameters["scheduleId"] ?: return@delete call.respond(HttpStatusCode.BadRequest)
                val scheduleUuid = UUID.fromString(scheduleIdStr)

                transaction {
                    SchedulesTable.deleteWhere { id eq scheduleUuid }
                }
                call.respond(HttpStatusCode.OK, mapOf("message" to "Занятие успешно удалено"))
            }
        }

        // ГЛОБАЛЬНОЕ РАСПИСАНИЕ ПОЛЬЗОВАТЕЛЯ (ПРЕПОДАВАТЕЛЯ)
        route("/api/users/{userId}/schedules") {
            get {
                val userIdStr = call.parameters["userId"] ?: return@get call.respond(HttpStatusCode.BadRequest)
                val userUuid = UUID.fromString(userIdStr)

                val schedules = transaction {
                    (SchedulesTable
                        .innerJoin(CoursesTable, { SchedulesTable.courseId }, { CoursesTable.id })
                        .leftJoin(UsersTable, { SchedulesTable.teacherId }, { UsersTable.id }))
                        // Ищем все занятия по всем школам, где этот юзер — преподаватель
                        .select { SchedulesTable.teacherId eq userUuid }
                        .map { row ->
                            val teacherName = if (row[SchedulesTable.teacherId] != null) {
                                "${row[UsersTable.name]} ${row[UsersTable.surname]}"
                            } else {
                                "Преподаватель не назначен"
                            }

                            ScheduleResponse(
                                id = row[SchedulesTable.id].toString(),
                                courseId = row[SchedulesTable.courseId].toString(),
                                courseTitle = row[CoursesTable.title],
                                teacherId = row[SchedulesTable.teacherId]?.toString(),
                                teacherName = teacherName,
                                lessonTitle = row[SchedulesTable.lessonTitle],
                                startTime = row[SchedulesTable.startTime].toString(),
                                endTime = row[SchedulesTable.endTime].toString(),
                                roomNumber = row[SchedulesTable.roomNumber] ?: "Онлайн"
                            )
                        }
                }
                call.respond(HttpStatusCode.OK, schedules)
            }
        }

    }
}