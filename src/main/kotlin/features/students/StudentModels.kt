package features.students

import kotlinx.serialization.Serializable

// Для блока "Прогресс обучения" (94% и 12 из 15)
@Serializable
data class StudentProgressResponse(
    val totalCourses: Int,
    val completedCourses: Int,
    val overallProgressPercent: Int
)

// Для горизонтальной ленты "В процессе обучения"
@Serializable
data class ActiveCourseResponse(
    val courseId: String,
    val title: String,
    val complexity: String,
    val progressPercent: Int,
    val coverUrl: String?,
    val startDate: String? = null,
    val endDate: String? = null,
    val teacherName: String? = null,
    val organizationName: String? = null,
    val studentsCount: Int = 0
)

// Для блока "Занятия на сегодня"
@Serializable
data class StudentScheduleResponse(
    val id: String,
    val lessonTitle: String,
    val courseTitle: String, // Название самого курса (Web-разработка)
    val startTime: String,
    val endTime: String,
    val teacherName: String, // Ковалев И.В.
    val roomNumber: String?
)

@Serializable
data class CourseCatalogResponse(
    val id: String,
    val title: String,
    val complexity: String,
    val startDate: String?,
    val endDate: String?,
    val teacherName: String,
    val organizationName: String,
    val studentsCount: Int,
    val isEnrolled: Boolean,
    val isFavorite: Boolean,
    val coverUrl: String?
)

@Serializable
data class TestResultResponse(
    val testName: String,
    val courseName: String,
    val teacherName: String,
    val score: Int,
    val isPassed: Boolean
)