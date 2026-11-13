package features.students

import features.courses.CertificateResponse
import features.courses.CertificatesTable
import features.courses.CourseTestsTable.isFinalExam
import features.courses.CourseTestsTable.passingScore
import features.courses.CoursesTable
import features.courses.EnrollmentsTable
import features.courses.SubmitTestResponse
import features.courses.TestResultsTable.isPassed
import features.organizations.OrganizationsTable
import features.schedules.SchedulesTable
import features.users.UsersTable
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.request.receive
import io.ktor.server.response.*
import io.ktor.server.routing.*
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.transactions.transaction
import java.time.LocalDate
import java.util.UUID



fun Application.studentRoutes() {
    routing {
        route("/api/students/{userId}") {

            // 1. ПОЛУЧИТЬ ОБЩИЙ ПРОГРЕСС СТУДЕНТА
            get("/progress") {
                val userIdStr = call.parameters["userId"] ?: return@get call.respond(HttpStatusCode.BadRequest)
                val userId = UUID.fromString(userIdStr)

                val progress = transaction {
                    // Ищем все курсы, на которые записан студент
                    val enrollments = EnrollmentsTable.select { EnrollmentsTable.studentId eq userId }.toList()

                    val total = enrollments.size
                    val completed = enrollments.count { it[EnrollmentsTable.progressPercent] == 100 }

                    // Считаем средний процент прохождения по всем курсам
                    val avg = if (total > 0) enrollments.map { it[EnrollmentsTable.progressPercent] }.average().toInt() else 0

                    StudentProgressResponse(total, completed, avg)
                }
                call.respond(HttpStatusCode.OK, progress)
            }

            // 2. ПОЛУЧИТЬ КУРСЫ "В ПРОЦЕССЕ" (Горизонтальная лента)
            get("/courses/active") {
                val userIdStr = call.parameters["userId"] ?: return@get call.respond(HttpStatusCode.BadRequest)
                val userId = java.util.UUID.fromString(userIdStr)

                val activeCourses = transaction {
                    // ЯВНО УКАЗЫВАЕМ ПОЛЯ ДЛЯ СВЯЗИ ТАБЛИЦ, ИНАЧЕ БАЗА ПАДАЕТ
                    EnrollmentsTable
                        .innerJoin(CoursesTable, { EnrollmentsTable.courseId }, { CoursesTable.id })
                        .leftJoin(UsersTable, { CoursesTable.teacherId }, { UsersTable.id })
                        .leftJoin(OrganizationsTable, { CoursesTable.organizationId }, { OrganizationsTable.id })
                        .select {
                            (EnrollmentsTable.studentId eq userId) and
                                    (EnrollmentsTable.progressPercent less 100) // Только те, что еще не закончены
                        }
                        .map { row ->
                            val teacherName = row[UsersTable.name]?.let {
                                "${row[UsersTable.surname]} ${it.take(1)}."
                            } ?: "Не назначен"

                            val orgName = row[OrganizationsTable.name] ?: "Неизвестная организация"
                            val currentCourseId = row[CoursesTable.id]

                            // Считаем общее количество студентов на этом курсе
                            val studentsCount = EnrollmentsTable
                                .select { EnrollmentsTable.courseId eq currentCourseId }
                                .count().toInt()

                            ActiveCourseResponse(
                                courseId = currentCourseId.toString(),
                                title = row[CoursesTable.title],
                                complexity = row[CoursesTable.complexity] ?: "Базовый",
                                progressPercent = row[EnrollmentsTable.progressPercent],
                                coverUrl = row[CoursesTable.coverUrl],
                                startDate = row[CoursesTable.startDate]?.toString(),
                                endDate = row[CoursesTable.endDate]?.toString(),
                                teacherName = teacherName,
                                organizationName = orgName,
                                studentsCount = studentsCount
                            )
                        }
                }
                call.respond(HttpStatusCode.OK, activeCourses)
            }

            // 3. ПОЛУЧИТЬ ЗАНЯТИЯ НА СЕГОДНЯ
            get("/schedules/today") {
                val userIdStr = call.parameters["userId"] ?: return@get call.respond(HttpStatusCode.BadRequest)
                val userId = UUID.fromString(userIdStr)
                val todayStr = LocalDate.now().toString() // "2026-11-04"

                val schedules = transaction {
                    SchedulesTable
                        .innerJoin(CoursesTable, { SchedulesTable.courseId }, { CoursesTable.id })
                        .innerJoin(EnrollmentsTable, { CoursesTable.id }, { EnrollmentsTable.courseId })
                        .leftJoin(UsersTable, { SchedulesTable.teacherId }, { UsersTable.id })
                        .select {
                            (EnrollmentsTable.studentId eq userId)
                        }
                        .mapNotNull { row ->
                            val startTime = row[SchedulesTable.startTime].toString()

                            // Фильтруем только сегодняшние занятия
                            if (startTime.startsWith(todayStr)) {
                                // Формируем инициалы препода (например: "Иванов И.")
                                val teacherName = row[UsersTable.name]?.let {
                                    "${row[UsersTable.surname]} ${it.take(1)}."
                                } ?: "Преподаватель не назначен"

                                StudentScheduleResponse(
                                    id = row[SchedulesTable.id].toString(),
                                    lessonTitle = row[SchedulesTable.lessonTitle],
                                    courseTitle = row[CoursesTable.title],
                                    startTime = startTime,
                                    endTime = row[SchedulesTable.endTime].toString(),
                                    teacherName = teacherName,
                                    roomNumber = row[SchedulesTable.roomNumber]
                                )
                            } else null
                        }
                }

                // Сортируем по времени (сначала утренние)
                val sortedSchedules = schedules.sortedBy { it.startTime }
                call.respond(HttpStatusCode.OK, sortedSchedules)
            }

            // 3.5 ПОЛУЧИТЬ ВСЕ ЗАНЯТИЯ (ДЛЯ КАЛЕНДАРЯ)
            get("/schedules") {
                val userIdStr = call.parameters["userId"] ?: return@get call.respond(HttpStatusCode.BadRequest)
                val userId = java.util.UUID.fromString(userIdStr)

                val schedules = transaction {
                    features.schedules.SchedulesTable
                        .innerJoin(CoursesTable, { features.schedules.SchedulesTable.courseId }, { CoursesTable.id })
                        .innerJoin(EnrollmentsTable, { CoursesTable.id }, { EnrollmentsTable.courseId })
                        .leftJoin(UsersTable, { features.schedules.SchedulesTable.teacherId }, { UsersTable.id })
                        .select {
                            (EnrollmentsTable.studentId eq userId)
                        }
                        .map { row ->
                            val teacherName = row[UsersTable.name]?.let {
                                "${row[UsersTable.surname]} ${it.take(1)}."
                            } ?: "Преподаватель не назначен"

                            StudentScheduleResponse(
                                id = row[features.schedules.SchedulesTable.id].toString(),
                                lessonTitle = row[features.schedules.SchedulesTable.lessonTitle],
                                courseTitle = row[CoursesTable.title],
                                startTime = row[features.schedules.SchedulesTable.startTime].toString(),
                                endTime = row[features.schedules.SchedulesTable.endTime].toString(),
                                teacherName = teacherName,
                                roomNumber = row[features.schedules.SchedulesTable.roomNumber]
                            )
                        }
                }

                // Сортируем по времени (сначала старые, потом новые, чтобы красиво ложились в календарь)
                val sortedSchedules = schedules.sortedBy { it.startTime }
                call.respond(io.ktor.http.HttpStatusCode.OK, sortedSchedules)
            }

            // 4. КАТАЛОГ КУРСОВ (Все доступные курсы с пагинацией/фильтрами)
            get("/catalog") {
                // В идеале здесь должны быть query-параметры для фильтрации (orgId, complexity и т.д.)
                val userIdStr = call.parameters["userId"] ?: return@get call.respond(HttpStatusCode.BadRequest)
                val userId = UUID.fromString(userIdStr)

                val catalogCourses = transaction {
                    CoursesTable
                        .leftJoin(UsersTable, { CoursesTable.teacherId }, { UsersTable.id })
                        .leftJoin(OrganizationsTable, { CoursesTable.organizationId }, { OrganizationsTable.id })
                        .selectAll()
                        .map { row ->
                            val teacherName = row[UsersTable.name]?.let {
                                "${row[UsersTable.surname]} ${it.take(1)}."
                            } ?: "Не назначен"

                            val orgName = row[OrganizationsTable.name] ?: "Неизвестная организация"

                            // Считаем количество записанных студентов
                            val studentsCount = EnrollmentsTable
                                .select { EnrollmentsTable.courseId eq row[CoursesTable.id] }
                                .count().toInt()

                            val isEnrolled = EnrollmentsTable
                                .select { (EnrollmentsTable.courseId eq row[CoursesTable.id]) and (EnrollmentsTable.studentId eq userId) }
                                .count() > 0

                            val isFavorite = features.courses.FavoriteCoursesTable
                                .select { (features.courses.FavoriteCoursesTable.courseId eq row[CoursesTable.id]) and (features.courses.FavoriteCoursesTable.studentId eq userId) }
                                .count() > 0

                            CourseCatalogResponse( // Создай эту модель в StudentModels.kt
                                id = row[CoursesTable.id].toString(),
                                title = row[CoursesTable.title],
                                complexity = row[CoursesTable.complexity] ?: "Базовый",
                                startDate = row[CoursesTable.startDate]?.toString(),
                                endDate = row[CoursesTable.endDate]?.toString(),
                                teacherName = teacherName,
                                organizationName = orgName,
                                studentsCount = studentsCount,
                                isEnrolled = isEnrolled,
                                isFavorite = isFavorite,
                                coverUrl = row[CoursesTable.coverUrl]
                            )
                        }
                }
                call.respond(HttpStatusCode.OK, catalogCourses)
            }

            // 4.5 ПОЛУЧИТЬ ИЗБРАННЫЕ КУРСЫ
            get("/favorites") {
                val userIdStr = call.parameters["userId"] ?: return@get call.respond(HttpStatusCode.BadRequest)
                val userId = UUID.fromString(userIdStr)

                val favoriteCourses = transaction {
                    // Ищем только те курсы, которые есть в таблице избранного для этого студента
                    (features.courses.FavoriteCoursesTable innerJoin CoursesTable)
                        .leftJoin(UsersTable, { CoursesTable.teacherId }, { UsersTable.id })
                        .leftJoin(OrganizationsTable, { CoursesTable.organizationId }, { OrganizationsTable.id })
                        .select { features.courses.FavoriteCoursesTable.studentId eq userId }
                        .map { row ->
                            val teacherName = row[UsersTable.name]?.let {
                                "${row[UsersTable.surname]} ${it.take(1)}."
                            } ?: "Не назначен"

                            val orgName = row[OrganizationsTable.name] ?: "Неизвестная организация"

                            val studentsCount = EnrollmentsTable
                                .select { EnrollmentsTable.courseId eq row[CoursesTable.id] }
                                .count().toInt()

                            val isEnrolled = EnrollmentsTable
                                .select { (EnrollmentsTable.courseId eq row[CoursesTable.id]) and (EnrollmentsTable.studentId eq userId) }
                                .count() > 0

                            CourseCatalogResponse(
                                id = row[CoursesTable.id].toString(),
                                title = row[CoursesTable.title],
                                complexity = row[CoursesTable.complexity] ?: "Базовый",
                                startDate = row[CoursesTable.startDate]?.toString(),
                                endDate = row[CoursesTable.endDate]?.toString(),
                                teacherName = teacherName,
                                organizationName = orgName,
                                studentsCount = studentsCount,
                                isEnrolled = isEnrolled,
                                isFavorite = true, // Это избранное, значит точно true
                                coverUrl = row[CoursesTable.coverUrl]
                            )
                        }
                }
                call.respond(HttpStatusCode.OK, favoriteCourses)
            }

            // 4.6 ПЕРЕКЛЮЧИТЬ ИЗБРАННОЕ (Добавить/Удалить)
            post("/courses/{courseId}/favorite") {
                val userIdStr = call.parameters["userId"] ?: return@post call.respond(HttpStatusCode.BadRequest)
                val courseIdStr = call.parameters["courseId"] ?: return@post call.respond(HttpStatusCode.BadRequest)

                val userId = UUID.fromString(userIdStr)
                val courseId = UUID.fromString(courseIdStr)

                // 1. Транзакция только работает с базой и возвращает строку статуса
                val resultStatus = transaction {
                    val existing = features.courses.FavoriteCoursesTable.select {
                        (features.courses.FavoriteCoursesTable.studentId eq userId) and (features.courses.FavoriteCoursesTable.courseId eq courseId)
                    }.singleOrNull()

                    if (existing != null) {
                        // Если уже в избранном - удаляем
                        features.courses.FavoriteCoursesTable.deleteWhere {
                            (studentId eq userId) and (features.courses.FavoriteCoursesTable.courseId eq courseId)
                        }
                        "removed"
                    } else {
                        // Если нет в избранном - добавляем
                        features.courses.FavoriteCoursesTable.insert {
                            it[studentId] = userId
                            it[this.courseId] = courseId
                        }
                        "added"
                    }
                }

                // 2. А отвечаем мы УЖЕ СНАРУЖИ транзакции
                call.respond(HttpStatusCode.OK, mapOf("status" to resultStatus))
            }

            // 5. ЗАПИСАТЬСЯ НА КУРС
            post("/courses/{courseId}/enroll") {
                val userIdStr = call.parameters["userId"] ?: return@post call.respond(HttpStatusCode.BadRequest)
                val courseIdStr = call.parameters["courseId"] ?: return@post call.respond(HttpStatusCode.BadRequest)

                val userId = UUID.fromString(userIdStr)
                val courseId = UUID.fromString(courseIdStr)

                try {
                    transaction {
                        // Проверяем, не записан ли уже студент (защита от двойного клика)
                        val existing = EnrollmentsTable.select {
                            (EnrollmentsTable.studentId eq userId) and (EnrollmentsTable.courseId eq courseId)
                        }.singleOrNull()

                        if (existing == null) {
                            EnrollmentsTable.insert {
                                it[EnrollmentsTable.studentId] = userId
                                it[EnrollmentsTable.courseId] = courseId
                                it[EnrollmentsTable.progressPercent] = 0
                            }
                        }



                    }
                    call.respond(HttpStatusCode.OK, mapOf("message" to "Успешная запись на курс"))
                } catch (e: Exception) {
                    call.respond(HttpStatusCode.InternalServerError, mapOf("error" to e.message))
                }
            }

            // 6. ПОЛУЧИТЬ СТРУКТУРУ КУРСА ДЛЯ СТУДЕНТА (Модули и уроки)
            get("/courses/{courseId}/hierarchy") {
                val courseIdStr = call.parameters["courseId"] ?: return@get call.respond(HttpStatusCode.BadRequest)
                val userIdStr = call.parameters["userId"] ?: return@get call.respond(HttpStatusCode.BadRequest)

                val courseId = java.util.UUID.fromString(courseIdStr)
                val userId = java.util.UUID.fromString(userIdStr)

                val hierarchy = transaction {
                    val courseRow = CoursesTable.select { CoursesTable.id eq courseId }.singleOrNull()
                        ?: return@transaction null

                    // 1. Достаем все пройденные ID разделов для этого студента в этом курсе
                    val completedSections = features.courses.SectionProgressTable
                        .select { (features.courses.SectionProgressTable.studentId eq userId) and (features.courses.SectionProgressTable.courseId eq courseId) }
                        .map { it[features.courses.SectionProgressTable.sectionId] }
                        .toSet()

                    // 2. Флаг логики: самый первый урок всегда открыт
                    var previousCompleted = true

                    val modules = features.courses.CourseModulesTable.select { features.courses.CourseModulesTable.courseId eq courseId }
                        .orderBy(features.courses.CourseModulesTable.orderIndex to SortOrder.ASC)
                        .map { modRow ->
                            val moduleId = modRow[features.courses.CourseModulesTable.id]

                            val sections = features.courses.ModuleSectionsTable.select { features.courses.ModuleSectionsTable.moduleId eq moduleId }
                                .orderBy(features.courses.ModuleSectionsTable.orderIndex to SortOrder.ASC)
                                .map { secRow ->
                                    val sectionId = secRow[features.courses.ModuleSectionsTable.id]
                                    val secType = secRow[features.courses.ModuleSectionsTable.type].name

                                    // Проверяем прогресс
                                    val isCompleted = completedSections.contains(sectionId)
                                    // Урок открыт, если он пройден ИЛИ если пройден ПРЕДЫДУЩИЙ
                                    val isUnlocked = isCompleted || previousCompleted

                                    // Сохраняем состояние этого урока для следующего цикла
                                    previousCompleted = isCompleted

                                    features.courses.SectionResponse(
                                        id = sectionId.toString(),
                                        title = secRow[features.courses.ModuleSectionsTable.title],
                                        type = secType,
                                        orderIndex = secRow[features.courses.ModuleSectionsTable.orderIndex],
                                        material = null,
                                        testId = if (secType == "test") {
                                            features.courses.CourseTestsTable.select { features.courses.CourseTestsTable.sectionId eq sectionId }
                                                .singleOrNull()?.get(features.courses.CourseTestsTable.id)?.toString()
                                        } else null,
                                        isCompleted = isCompleted,
                                        isUnlocked = isUnlocked
                                    )
                                }

                            features.courses.ModuleResponse(
                                id = moduleId.toString(),
                                title = modRow[features.courses.CourseModulesTable.title],
                                orderIndex = modRow[features.courses.CourseModulesTable.orderIndex],
                                sections = sections
                            )
                        }

                    features.courses.CourseHierarchyResponse(
                        id = courseId.toString(),
                        title = courseRow[CoursesTable.title],
                        description = courseRow[CoursesTable.description],
                        modules = modules
                    )
                }

                if (hierarchy != null) {
                    call.respond(HttpStatusCode.OK, hierarchy)
                } else {
                    call.respond(HttpStatusCode.NotFound, mapOf("error" to "Курс не найден"))
                }
            }

            // 7. ОТМЕТИТЬ РАЗДЕЛ КАК ПРОЙДЕННЫЙ
            post("/courses/{courseId}/sections/{sectionId}/complete") {
                val userId = java.util.UUID.fromString(call.parameters["userId"])
                val courseId = java.util.UUID.fromString(call.parameters["courseId"])
                val sectionId = java.util.UUID.fromString(call.parameters["sectionId"])

                transaction {
                    // 1. Проверяем, не отмечали ли мы этот урок ранее (защита от повторных кликов)
                    val existing = features.courses.SectionProgressTable.select {
                        (features.courses.SectionProgressTable.studentId eq userId) and (features.courses.SectionProgressTable.sectionId eq sectionId)
                    }.singleOrNull()

                    if (existing == null) {
                        // 2. Отмечаем урок как пройденный
                        features.courses.SectionProgressTable.insert {
                            it[this.studentId] = userId
                            it[this.courseId] = courseId
                            it[this.sectionId] = sectionId
                        }

                        // 3. Пересчитываем общий процент прогресса для курса
                        // Считаем общее количество уроков в курсе
                        val totalSections = features.courses.ModuleSectionsTable
                            .innerJoin(features.courses.CourseModulesTable)
                            .select { features.courses.CourseModulesTable.courseId eq courseId }
                            .count().toInt()

                        if (totalSections > 0) {
                            // Считаем количество пройденных уроков
                            val completed = features.courses.SectionProgressTable
                                .select { (features.courses.SectionProgressTable.studentId eq userId) and (features.courses.SectionProgressTable.courseId eq courseId) }
                                .count().toInt()

                            val percent = (completed * 100) / totalSections

                            // Обновляем прогресс в таблице записей
                            EnrollmentsTable.update({
                                (EnrollmentsTable.studentId eq userId) and (EnrollmentsTable.courseId eq courseId)
                            }) {
                                it[progressPercent] = percent
                            }
                        }
                    }
                }
                call.respond(HttpStatusCode.OK, mapOf("message" to "Раздел успешно пройден"))
            }

            // 8. ПОЛУЧИТЬ МАТЕРИАЛЫ РАЗДЕЛА (КОНСПЕКТ И ВЛОЖЕНИЯ)
            get("/courses/{courseId}/sections/{sectionId}") {
                val sectionIdStr = call.parameters["sectionId"] ?: return@get call.respond(HttpStatusCode.BadRequest)
                val sectionId = java.util.UUID.fromString(sectionIdStr)

                val material = transaction {
                    features.courses.SectionMaterialsTable
                        .select { features.courses.SectionMaterialsTable.sectionId eq sectionId }
                        .singleOrNull()?.let { row ->
                            features.courses.SectionMaterialResponse(
                                videoUrl = row[features.courses.SectionMaterialsTable.videoUrl],
                                contentText = row[features.courses.SectionMaterialsTable.contentText],
                                attachmentUrl = row[features.courses.SectionMaterialsTable.attachmentUrl]
                            )
                        }
                }

                if (material != null) {
                    call.respond(HttpStatusCode.OK, material)
                } else {
                    call.respond(HttpStatusCode.NotFound, mapOf("error" to "Материалы не найдены"))
                }
            }

            // 9. ПОЛУЧИТЬ ТЕСТ СО ВСЕМИ ВОПРОСАМИ (ДЛЯ СТУДЕНТА)
            get("/courses/{courseId}/tests/{testId}") {
                val testIdStr = call.parameters["testId"] ?: return@get call.respond(HttpStatusCode.BadRequest)
                val testId = java.util.UUID.fromString(testIdStr)

                val userIdStr = call.parameters["userId"] ?: return@get call.respond(HttpStatusCode.BadRequest)
                val courseIdStr = call.parameters["courseId"] ?: return@get call.respond(HttpStatusCode.BadRequest)
                val userId = java.util.UUID.fromString(userIdStr)
                val courseId = java.util.UUID.fromString(courseIdStr)

                val testResponse = transaction {
                    val testRow = features.courses.CourseTestsTable.select { features.courses.CourseTestsTable.id eq testId }.singleOrNull()
                        ?: return@transaction null

                    val questions = features.courses.TestQuestionsTable.select { features.courses.TestQuestionsTable.testId eq testId }
                        .orderBy(features.courses.TestQuestionsTable.orderIndex to SortOrder.ASC)
                        .map { qRow ->
                            val qId = qRow[features.courses.TestQuestionsTable.id]
                            val options = features.courses.QuestionOptionsTable.select { features.courses.QuestionOptionsTable.questionId eq qId }
                                .orderBy(features.courses.QuestionOptionsTable.orderIndex to SortOrder.ASC)
                                .map { oRow ->
                                    features.courses.OptionFullResponse(
                                        id = oRow[features.courses.QuestionOptionsTable.id].toString(),
                                        text = oRow[features.courses.QuestionOptionsTable.optionText],
                                        isCorrect = oRow[features.courses.QuestionOptionsTable.isCorrect], // Клиент сам проверит правильность
                                        orderIndex = oRow[features.courses.QuestionOptionsTable.orderIndex]
                                    )
                                }

                            features.courses.QuestionFullResponse(
                                id = qId.toString(),
                                type = qRow[features.courses.TestQuestionsTable.type].name,
                                questionText = qRow[features.courses.TestQuestionsTable.questionText],
                                referenceAnswer = qRow[features.courses.TestQuestionsTable.referenceAnswer],
                                orderIndex = qRow[features.courses.TestQuestionsTable.orderIndex],
                                options = options
                            )
                        }

                    val enrollmentId = features.courses.EnrollmentsTable.select {
                        (features.courses.EnrollmentsTable.studentId eq userId) and (features.courses.EnrollmentsTable.courseId eq courseId)
                    }.singleOrNull()?.get(features.courses.EnrollmentsTable.id)

                    val pastScore = enrollmentId?.let { eId ->
                        features.courses.TestResultsTable.select {
                            (features.courses.TestResultsTable.testId eq testId) and (features.courses.TestResultsTable.enrollmentId eq eId)
                        }.map { it[features.courses.TestResultsTable.score] }.firstOrNull()
                    }

                    features.courses.TestFullResponse(
                        id = testId.toString(),
                        title = testRow[features.courses.CourseTestsTable.title],
                        passingScore = testRow[features.courses.CourseTestsTable.passingScore],
                        timeLimitMinutes = testRow[features.courses.CourseTestsTable.timeLimitMinutes], // <--
                        shuffleQuestions = testRow[features.courses.CourseTestsTable.shuffleQuestions], // <--
                        showCorrectAnswers = testRow[features.courses.CourseTestsTable.showCorrectAnswers],
                        shuffleOptions = testRow[features.courses.CourseTestsTable.shuffleOptions],
                        previousScore = pastScore,
                        questions = questions
                    )
                }

                if (testResponse != null) {
                    call.respond(HttpStatusCode.OK, testResponse)
                } else {
                    call.respond(HttpStatusCode.NotFound, mapOf("error" to "Тест не найден"))
                }
            }

            // 10. ЗАВЕРШИТЬ ТЕСТ И СОХРАНИТЬ РЕЗУЛЬТАТ
            post("/courses/{courseId}/tests/{testId}/submit") {
                val userIdStr = call.parameters["userId"] ?: return@post call.respond(HttpStatusCode.BadRequest, "No userId")
                val courseIdStr = call.parameters["courseId"] ?: return@post call.respond(HttpStatusCode.BadRequest, "No courseId")
                val testIdStr = call.parameters["testId"] ?: return@post call.respond(HttpStatusCode.BadRequest, "No testId")

                val userId = java.util.UUID.fromString(userIdStr)
                val courseId = java.util.UUID.fromString(courseIdStr)
                val testId = java.util.UUID.fromString(testIdStr)

                val request = call.receive<Map<String, Int>>()
                val correctAnswers = request["correctAnswersCount"] ?: 0

                try {
                    // Записываем результат работы транзакции в переменную responseData
                    val responseData: SubmitTestResponse = transaction {
                        // 1. Проверяем запись на курс
                        val enrollment = features.courses.EnrollmentsTable.select {
                            (features.courses.EnrollmentsTable.studentId eq userId) and (features.courses.EnrollmentsTable.courseId eq courseId)
                        }.singleOrNull()
                        val enrollmentId = enrollment?.get(features.courses.EnrollmentsTable.id)

                        // 2. Достаем инфу о тесте
                        val testRecord = features.courses.CourseTestsTable.select { features.courses.CourseTestsTable.id eq testId }.singleOrNull()
                            ?: throw Exception("Тест не найден")
                        val passingScore = testRecord[features.courses.CourseTestsTable.passingScore]
                        val sectionId = testRecord[features.courses.CourseTestsTable.sectionId]
                        val isFinalExam = testRecord[features.courses.CourseTestsTable.isFinalExam]

                        val totalQuestions = features.courses.TestQuestionsTable.select { features.courses.TestQuestionsTable.testId eq testId }.count().toInt()
                        val scorePercent = if (totalQuestions > 0) (correctAnswers * 100) / totalQuestions else 0
                        val isPassed = scorePercent >= passingScore

                        // 3. Пишем в базу
                        if (enrollmentId != null) {
                            val existingResultRow = features.courses.TestResultsTable.select {
                                (features.courses.TestResultsTable.testId eq testId) and (features.courses.TestResultsTable.enrollmentId eq enrollmentId)
                            }.firstOrNull()

                            if (existingResultRow == null) {
                                features.courses.TestResultsTable.insert {
                                    it[this.testId] = testId
                                    it[this.enrollmentId] = enrollmentId
                                    it[score] = scorePercent
                                    it[this.isPassed] = isPassed
                                }
                            } else {
                                features.courses.TestResultsTable.update({
                                    features.courses.TestResultsTable.id eq existingResultRow[features.courses.TestResultsTable.id]
                                }) {
                                    it[score] = scorePercent
                                    it[this.isPassed] = isPassed
                                }
                            }
                        }

                        // 4. Открываем следующий урок
                        if (isPassed && sectionId != null) {
                            val existingProgress = features.courses.SectionProgressTable.select {
                                (features.courses.SectionProgressTable.studentId eq userId) and (features.courses.SectionProgressTable.sectionId eq sectionId)
                            }.singleOrNull()

                            if (existingProgress == null) {
                                features.courses.SectionProgressTable.insert {
                                    it[this.studentId] = userId
                                    it[this.courseId] = courseId
                                    it[this.sectionId] = sectionId
                                }
                            }
                        }

                        // 5. ФИНАЛ КУРСА: ВЫДАЧА СЕРТИФИКАТА
                        if (isPassed && isFinalExam && enrollmentId != null) {
                            val existingCert = features.courses.CertificatesTable.select {
                                (features.courses.CertificatesTable.studentId eq userId) and (features.courses.CertificatesTable.courseId eq courseId)
                            }.singleOrNull()

                            if (existingCert == null) {
                                features.courses.CertificatesTable.insert {
                                    it[this.studentId] = userId
                                    it[this.courseId] = courseId
                                    it[this.finalScore] = scorePercent
                                }
                                features.courses.EnrollmentsTable.update({
                                    features.courses.EnrollmentsTable.id eq enrollmentId
                                }) {
                                    it[progressPercent] = 100
                                }
                            }
                        }

                        // --- ВОЗВРАЩАЕМ ЭТИ ДАННЫЕ НАРУЖУ ИЗ ТРАНЗАКЦИИ ---
                        SubmitTestResponse(
                            message = "Тест завершен",
                            isPassed = isPassed,
                            isFinalExam = isFinalExam,
                            score = scorePercent,
                            passingScore = passingScore
                        )
                    } // Конец блока transaction

                    // Теперь call.respond спокойно видит всю информацию!
                    call.respond(io.ktor.http.HttpStatusCode.OK, responseData)

                } catch (e: Exception) {
                    call.respond(io.ktor.http.HttpStatusCode.InternalServerError, mapOf("error" to e.localizedMessage))
                }
            }

            // 11. ПОЛУЧИТЬ ОЦЕНКИ СТУДЕНТА (ИСТОРИЯ ТЕСТОВ)
            get("/grades") {
                val userIdStr = call.parameters["userId"] ?: return@get call.respond(HttpStatusCode.BadRequest)
                val userId = java.util.UUID.fromString(userIdStr)

                val grades = transaction {
                    // ЯВНО указываем условия для JOIN, чтобы Exposed не запутался и не уронил базу
                    features.courses.TestResultsTable
                        .innerJoin(EnrollmentsTable, { features.courses.TestResultsTable.enrollmentId }, { EnrollmentsTable.id })
                        .innerJoin(features.courses.CourseTestsTable, { features.courses.TestResultsTable.testId }, { features.courses.CourseTestsTable.id })
                        .innerJoin(CoursesTable, { EnrollmentsTable.courseId }, { CoursesTable.id })
                        .leftJoin(UsersTable, { CoursesTable.teacherId }, { UsersTable.id })
                        .select {
                            EnrollmentsTable.studentId eq userId
                        }
                        .map { row ->
                            // Формируем красивое имя препода (например, "Савицкий И.")
                            val teacherName = row[UsersTable.name]?.let {
                                "${row[UsersTable.surname]} ${it.take(1)}."
                            } ?: "Не назначен"

                            TestResultResponse(
                                testName = row[features.courses.CourseTestsTable.title],
                                courseName = row[CoursesTable.title],
                                teacherName = teacherName,
                                score = row[features.courses.TestResultsTable.score],
                                isPassed = row[features.courses.TestResultsTable.isPassed]
                            )
                        }
                }

                // Можно отсортировать, чтобы новые тесты были сверху.
                // Пока просто переворачиваем список.
                call.respond(HttpStatusCode.OK, grades.reversed())
            }

            // 12. ПОЛУЧИТЬ СЕРТИФИКАТЫ СТУДЕНТА
            get("/certificates") {
                val userIdStr = call.parameters["userId"] ?: return@get call.respond(HttpStatusCode.BadRequest)
                val userId = java.util.UUID.fromString(userIdStr)

                val certs = transaction {
                    features.courses.CertificatesTable
                        .innerJoin(CoursesTable, { features.courses.CertificatesTable.courseId }, { CoursesTable.id })
                        .select { features.courses.CertificatesTable.studentId eq userId }
                        .map { row ->
                            CertificateResponse(
                                id = row[CertificatesTable.id].toString(),
                                courseName = row[CoursesTable.title],
                                // Отрезаем миллисекунды и Т, оставляем только дату
                                issueDate = row[CertificatesTable.issuedAt].toString().split("T")[0],
                                finalScore = row[CertificatesTable.finalScore]
                            )
                        }
                }
                // Сортируем: свежие сверху
                call.respond(HttpStatusCode.OK, certs.sortedByDescending { it.issueDate })
            }



        }
    }


}