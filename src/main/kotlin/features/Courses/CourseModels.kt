package features.courses

import features.organizations.OrganizationsTable
import features.users.UsersTable
import features.users.PGEnum
import kotlinx.serialization.Serializable
import org.jetbrains.exposed.sql.Table
import org.jetbrains.exposed.sql.javatime.CurrentDateTime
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
    val complexity = varchar(name = "complexity", length = 50).nullable()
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

// Таблица разделов внутри модуля (уроки, видео, тесты)
object ModuleSectionsTable : Table("module_sections") {
    val id = uuid("id").autoGenerate()
    val moduleId = uuid("module_id").references(CourseModulesTable.id)
    val title = varchar("title", 255)
    // Custom enum in Postgres requires special mapping, here we use string for simplicity if not defined as custom enum in Exposed config yet.
    // Assuming you have PGEnum setup, use it. Otherwise, fallback to varchar.
    val type = customEnumeration("type", "section_type", { value -> SectionType.valueOf(value as String) }, { PGEnum("section_type", it) })
    val orderIndex = integer("order_index")
    val createdAt = datetime("created_at").defaultExpression(org.jetbrains.exposed.sql.javatime.CurrentDateTime)

    override val primaryKey = PrimaryKey(id)
}

// Таблица содержимого (текст/видео)
object SectionMaterialsTable : Table("section_materials") {
    val id = uuid("id").autoGenerate()
    val sectionId = uuid("section_id").references(ModuleSectionsTable.id)
    val videoUrl = varchar("video_url", 255).nullable()
    val contentText = text("content_text").nullable()
    val attachmentUrl = varchar("attachment_url", 255).nullable()

    override val primaryKey = PrimaryKey(id)
}

// Таблица тестов
object CourseTestsTable : Table("course_tests") {
    val id = uuid("id").autoGenerate()
    val courseId = uuid("course_id").references(CoursesTable.id)
    val title = varchar("title", 255)
    val passingScore = integer("passing_score").default(50)
    val sectionId = uuid("section_id").references(ModuleSectionsTable.id).nullable()
    val timeLimitMinutes = integer("time_limit_minutes").nullable()
    val maxAttempts = integer("max_attempts").default(1)
    val showCorrectAnswers = bool("show_correct_answers").default(false)
    val showScore = bool("show_score").default(true)
    val shuffleQuestions = bool("shuffle_questions").default(false)
    val shuffleOptions = bool("shuffle_options").default(false)
    val isFinalExam = bool("is_final_exam").default(false)
    val createdAt = datetime("created_at").defaultExpression(org.jetbrains.exposed.sql.javatime.CurrentDateTime)

    override val primaryKey = PrimaryKey(id)
}

// Таблица: Вопросы теста
object TestQuestionsTable : Table("test_questions") {
    val id = uuid("id").autoGenerate()
    val testId = uuid("test_id").references(CourseTestsTable.id)
    val type = customEnumeration("type", "question_type", { value -> QuestionType.valueOf(value as String) }, { PGEnum("question_type", it) })
    val questionText = text("question_text")
    val referenceAnswer = text("reference_answer").nullable()
    val orderIndex = integer("order_index")

    override val primaryKey = PrimaryKey(id)
}

// Таблица: Варианты ответов (для radio и checkbox)
object QuestionOptionsTable : Table("question_options") {
    val id = uuid("id").autoGenerate()
    val questionId = uuid("question_id").references(TestQuestionsTable.id)
    val optionText = text("option_text")
    val isCorrect = bool("is_correct").default(false)
    val orderIndex = integer("order_index")

    override val primaryKey = PrimaryKey(id)
}

// Таблица: Записи (Связь студентов с курсами)
object EnrollmentsTable : Table("enrollments") {
    val id = uuid("id").autoGenerate()
    val studentId = uuid("student_id").references(UsersTable.id)
    val courseId = uuid("course_id").references(CoursesTable.id)
    val progressPercent = integer("progress_percent").default(0)
    val enrollmentDate = datetime("enrollment_date").defaultExpression(org.jetbrains.exposed.sql.javatime.CurrentDateTime)

    override val primaryKey = PrimaryKey(id)
}

// Таблица: Оценки (Результаты тестов)
object TestResultsTable : Table("test_results") {
    val id = uuid("id").autoGenerate()
    val testId = uuid("test_id").references(CourseTestsTable.id)
    val enrollmentId = uuid("enrollment_id").references(EnrollmentsTable.id)
    val score = integer("score")
    val isPassed = bool("is_passed")
    val attemptDate = datetime("attempt_date").defaultExpression(org.jetbrains.exposed.sql.javatime.CurrentDateTime)

    override val primaryKey = PrimaryKey(id)
}

object SectionProgressTable : Table("section_progress") {
    val id = uuid("id").autoGenerate()
    val studentId = uuid("student_id").references(UsersTable.id)
    val courseId = uuid("course_id").references(CoursesTable.id)
    val sectionId = uuid("section_id").references(ModuleSectionsTable.id)
    val completedAt = datetime("completed_at").defaultExpression(org.jetbrains.exposed.sql.javatime.CurrentDateTime)

    override val primaryKey = PrimaryKey(id)
}

// Таблица избранных курсов
object FavoriteCoursesTable : Table("favorite_courses") {
    val id = uuid("id").autoGenerate().uniqueIndex()
    val studentId = uuid("student_id").references(features.users.UsersTable.id)
    val courseId = uuid("course_id").references(CoursesTable.id)
    override val primaryKey = PrimaryKey(id)
}

// Таблица: Выданные сертификаты
object CertificatesTable : Table("certificates") {
    val id = uuid("id").autoGenerate()
    val studentId = uuid("student_id").references(UsersTable.id)
    val courseId = uuid("course_id").references(CoursesTable.id)
    val finalScore = integer("final_score")
    val issuedAt = datetime("issued_at").defaultExpression(org.jetbrains.exposed.sql.javatime.CurrentDateTime)
    val certificateUrl = varchar("certificate_url", 255).nullable()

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
    val categoryId: String? = null,
    val complexity: String? = null
)

// DTO для ответа (список курсов для дашборда)
@Serializable
data class CourseResponse(
    val id: String,
    val title: String,
    val categoryName: String?,
    val teacherName: String?,
    val teacherId: String?,
    val studentsCount: Int,
    val startDate: String?,
    val endDate: String?,
    val coverUrl: String?
)

// Запрос на создание модуля
@Serializable
data class CreateModuleRequest(
    val courseId: String,
    val title: String,
    val orderIndex: Int
)

// Запрос на создание раздела (Видео/Текст)
@Serializable
data class CreateSectionMaterialRequest(
    val moduleId: String,
    val title: String,
    val type: String, // "video" или "text"
    val orderIndex: Int,
    val videoUrl: String? = null,
    val contentText: String? = null,
    val attachmentUrl: String? = null
)

// DTO для выдачи полной структуры курса на Android
@Serializable
data class CourseHierarchyResponse(
    val id: String,
    val title: String,
    val description: String?,
    val modules: List<ModuleResponse>
)

@Serializable
data class ModuleResponse(
    val id: String,
    val title: String,
    val orderIndex: Int,
    val sections: List<SectionResponse>
)

@Serializable
data class SectionResponse(
    val id: String,
    val title: String,
    val type: String,
    val orderIndex: Int,
    val material: SectionMaterialResponse? = null,
    val testId: String? = null,
    val isCompleted: Boolean = false, // <-- НОВОЕ ПОЛЕ
    val isUnlocked: Boolean = false
)

@Serializable
data class SectionMaterialResponse(
    val videoUrl: String?,
    val contentText: String?,
    val attachmentUrl: String?
)

// DTO для обновления порядка разделов при Drag-and-Drop
@Serializable
data class ReorderRequest(
    val items: List<ReorderItem>
)

@Serializable
data class ReorderItem(
    val id: String,
    val orderIndex: Int,
    val moduleId: String // Позволяет привязать раздел к новому модулю
)

// Запрос на сохранение теста и его вопросов
@Serializable
data class CreateTestRequest(
    val title: String,
    val passingScore: Int,
    val questions: List<CreateQuestionRequest>
)

@Serializable
data class CreateQuestionRequest(
    val type: String, // "single_choice", "multiple_choice", "free_text"
    val questionText: String,
    val referenceAnswer: String? = null,
    val orderIndex: Int,
    val options: List<CreateOptionRequest>? = null
)

@Serializable
data class CreateOptionRequest(
    val text: String,
    val isCorrect: Boolean,
    val orderIndex: Int
)

// Запрос на публикацию теста (настройки)
@Serializable
data class PublishTestRequest(
    val moduleId: String,
    val timeLimitMinutes: Int,
    val maxAttempts: Int,
    val showCorrectAnswers: Boolean,
    val showScore: Boolean,
    val shuffleQuestions: Boolean,
    val shuffleOptions: Boolean,
    val isFinalExam: Boolean
)

@Serializable
data class TestFullResponse(
    val id: String,
    val title: String,
    val passingScore: Int,
    val timeLimitMinutes: Int? = null, // НОВОЕ ПОЛЕ
    val previousScore: Int? = null, // НОВОЕ ПОЛЕ
    val shuffleQuestions: Boolean = false, // НОВОЕ ПОЛЕ
    val shuffleOptions: Boolean = false,
    val showCorrectAnswers: Boolean = false,
    val questions: List<QuestionFullResponse>
)

@Serializable
data class QuestionFullResponse(
    val id: String,
    val type: String,
    val questionText: String,
    val referenceAnswer: String? = null,
    val orderIndex: Int,
    val options: List<OptionFullResponse>
)

@Serializable
data class OptionFullResponse(
    val id: String,
    val text: String,
    val isCorrect: Boolean,
    val orderIndex: Int
)

@Serializable
data class CourseParticipantResponse(
    val userId: String,
    val firstName: String,
    val lastName: String,
    val averageScore: Double
)

@Serializable
data class CertificateResponse(
    val id: String,
    val courseName: String,
    val issueDate: String,
    val finalScore: Int
)

@Serializable
data class SubmitTestResponse(
    val message: String,
    val isPassed: Boolean,
    val isFinalExam: Boolean,
    val score: Int,
    val passingScore: Int
)


