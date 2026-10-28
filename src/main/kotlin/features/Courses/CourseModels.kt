package features.courses

import features.organizations.OrganizationsTable
import features.users.UsersTable
import features.users.PGEnum
import kotlinx.serialization.Serializable
import org.jetbrains.exposed.sql.Table
import org.jetbrains.exposed.sql.javatime.date
import org.jetbrains.exposed.sql.javatime.datetime

// ENUM-ы для контента
enum class SectionType { video, text, test }
enum class QuestionType { single_choice, multiple_choice, free_text }

// Обновленная таблица курсов
object CoursesTable : Table("courses") {
    val id = uuid("id").autoGenerate()
    val title = varchar("title", 255)
    val description = text("description").nullable()
    val coverUrl = varchar("cover_url", 255).nullable()
    val organizationId = uuid("organization_id").references(OrganizationsTable.id)
    val teacherId = uuid("teacher_id").references(UsersTable.id).nullable()
    val categoryId = uuid("category_id").nullable() // Можно связать с CategoriesTable
    val startDate = datetime("start_date").nullable()
    val endDate = datetime("end_date").nullable()
    val createdAt = datetime("created_at").defaultExpression(org.jetbrains.exposed.sql.javatime.CurrentDateTime)

    override val primaryKey = PrimaryKey(id)
}

// Таблица модулей (Разделы 1, 2, 3...)
object CourseModulesTable : Table("course_modules") {
    val id = uuid("id").autoGenerate()
    val courseId = uuid("course_id").references(CoursesTable.id)
    val title = varchar("title", 255)
    val orderIndex = integer("order_index")
    val createdAt = datetime("created_at").defaultExpression(org.jetbrains.exposed.sql.javatime.CurrentDateTime)

    override val primaryKey = PrimaryKey(id)
}

// DTO для создания каркаса курса Локальным админом
@Serializable
data class CreateCourseRequest(
    val title: String,
    val description: String? = null,
    val teacherId: String? = null,
    val startDate: String? = null,
    val endDate: String? = null,
    val categoryId: String? = null
)

// DTO для ответа (список курсов для дашборда)
@Serializable
data class CourseResponse(
    val id: String,
    val title: String,
    val categoryName: String?,
    val teacherName: String?,
    val studentsCount: Int,
    val startDate: String?,
    val endDate: String?,
    val coverUrl: String?
)

