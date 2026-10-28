package features.schedules

import features.courses.CoursesTable
import features.users.UsersTable
import kotlinx.serialization.Serializable
import org.jetbrains.exposed.sql.Table
import org.jetbrains.exposed.sql.javatime.datetime

// Описание таблицы в базе данных
object SchedulesTable : Table("schedules") {
    val id = uuid("id").autoGenerate()
    val courseId = uuid("course_id").references(CoursesTable.id)
    val teacherId = uuid("teacher_id").references(UsersTable.id).nullable()
    val lessonTitle = varchar("lesson_title", 255)
    val startTime = datetime("start_time")
    val endTime = datetime("end_time")
    val roomNumber = varchar("room_number", 50).nullable()

    override val primaryKey = PrimaryKey(id)
}

// То, что улетает в Android
@Serializable
data class ScheduleResponse(
    val id: String,
    val courseId: String,
    val courseTitle: String,
    val teacherId: String?,
    val teacherName: String,
    val lessonTitle: String,
    val startTime: String,
    val endTime: String,
    val roomNumber: String
)

// То, что приходит от Android
@Serializable
data class ScheduleRequest(
    val courseId: String,
    val teacherId: String? = null,
    val lessonTitle: String,
    val startTime: String, // Формат: 2026-10-02T18:00:00
    val endTime: String,
    val roomNumber: String? = null
)