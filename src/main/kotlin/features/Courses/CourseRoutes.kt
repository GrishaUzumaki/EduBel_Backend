package features.courses

import features.users.UsersTable
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.inList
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
                                categoryName = row[CoursesTable.complexity] ?: "Базовый", // Заглушка, позже привяжешь CategoriesTable
                                teacherName = teacherName ?: "Не назначен",
                                teacherId = row[CoursesTable.teacherId]?.toString(),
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
                        it[complexity] = request.complexity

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
                        it[complexity] = request.complexity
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

            // ---------------------------------------------------------
            // УПРАВЛЕНИЕ КОНТЕНТОМ КУРСА (МОДУЛИ И РАЗДЕЛЫ)
            // ---------------------------------------------------------

            // Получить ПОЛНУЮ структуру курса (Курс -> Модули -> Разделы -> Материалы)
            get("/{courseId}/hierarchy") {
                val courseId = UUID.fromString(call.parameters["courseId"])

                val hierarchy = transaction {
                    // 1. Находим сам курс
                    val courseRow = CoursesTable.select { CoursesTable.id eq courseId }.singleOrNull()
                        ?: return@transaction null

                    // 2. Получаем все модули этого курса
                    val modules = CourseModulesTable.select { CourseModulesTable.courseId eq courseId }
                        .orderBy(CourseModulesTable.orderIndex to SortOrder.ASC)
                        .map { modRow ->
                            val moduleId = modRow[CourseModulesTable.id]

                            // 3. Для каждого модуля получаем его разделы
                            // 3. Для каждого модуля получаем его разделы
                            val sections = ModuleSectionsTable.select { ModuleSectionsTable.moduleId eq moduleId }
                                .orderBy(ModuleSectionsTable.orderIndex to SortOrder.ASC)
                                .map { secRow ->
                                    val sectionId = secRow[ModuleSectionsTable.id]
                                    val secType = secRow[ModuleSectionsTable.type].name

                                    var materialResponse: SectionMaterialResponse? = null
                                    var currentTestId: String? = null // <--- Переменная для ID теста

                                    if (secType == "text" || secType == "video") {
                                        val matRow = SectionMaterialsTable.select { SectionMaterialsTable.sectionId eq sectionId }.singleOrNull()
                                        if (matRow != null) {
                                            materialResponse = SectionMaterialResponse(
                                                videoUrl = matRow[SectionMaterialsTable.videoUrl],
                                                contentText = matRow[SectionMaterialsTable.contentText],
                                                attachmentUrl = matRow[SectionMaterialsTable.attachmentUrl]
                                            )
                                        }
                                    } else if (secType == "test") {
                                        // Если это тест, ищем его в таблице course_tests по sectionId
                                        val testRow = CourseTestsTable.select { CourseTestsTable.sectionId eq sectionId }.singleOrNull()
                                        if (testRow != null) {
                                            currentTestId = testRow[CourseTestsTable.id].toString()
                                        }
                                    }

                                    SectionResponse(
                                        id = sectionId.toString(),
                                        title = secRow[ModuleSectionsTable.title],
                                        type = secType,
                                        orderIndex = secRow[ModuleSectionsTable.orderIndex],
                                        material = materialResponse,
                                        testId = currentTestId // <--- Передаем ID теста на Android
                                    )
                                }

                            ModuleResponse(
                                id = moduleId.toString(),
                                title = modRow[CourseModulesTable.title],
                                orderIndex = modRow[CourseModulesTable.orderIndex],
                                sections = sections
                            )
                        }

                    // Собираем всё в один ответ
                    CourseHierarchyResponse(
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

            // Создать новый модуль
            post("/{courseId}/modules") {
                val courseId = UUID.fromString(call.parameters["courseId"])
                val request = call.receive<CreateModuleRequest>()

                val newModuleId = transaction {
                    CourseModulesTable.insert {
                        it[this.courseId] = courseId
                        it[title] = request.title
                        it[orderIndex] = request.orderIndex
                    }[CourseModulesTable.id]
                }

                call.respond(HttpStatusCode.Created, mapOf(
                    "message" to "Модуль создан",
                    "moduleId" to newModuleId.toString()
                ))
            }

            // Создать новый раздел (Теория или Видео) внутри модуля
            post("/{courseId}/modules/{moduleId}/sections") {
                val moduleId = UUID.fromString(call.parameters["moduleId"])
                val request = call.receive<CreateSectionMaterialRequest>()

                val sectionType = try {
                    SectionType.valueOf(request.type.lowercase())
                } catch (e: Exception) {
                    return@post call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Неверный тип раздела"))
                }

                transaction {
                    // 1. Создаем запись о разделе
                    val newSectionId = ModuleSectionsTable.insert {
                        it[this.moduleId] = moduleId
                        it[title] = request.title
                        it[type] = sectionType
                        it[orderIndex] = request.orderIndex
                    }[ModuleSectionsTable.id]

                    // 2. Сразу создаем запись с контентом для этого раздела
                    SectionMaterialsTable.insert {
                        it[sectionId] = newSectionId
                        it[videoUrl] = request.videoUrl
                        it[contentText] = request.contentText
                        it[attachmentUrl] = request.attachmentUrl
                    }
                }

                call.respond(HttpStatusCode.Created, mapOf("message" to "Раздел успешно создан"))
            }

            // ОБНОВЛЕНИЕ ПОРЯДКА И ПРИВЯЗКИ РАЗДЕЛОВ (DRAG-AND-DROP)
            put("/{courseId}/sections/reorder") {
                val request = call.receive<ReorderRequest>()

                transaction {
                    for (item in request.items) {
                        ModuleSectionsTable.update({ ModuleSectionsTable.id eq java.util.UUID.fromString(item.id) }) {
                            it[orderIndex] = item.orderIndex
                            it[moduleId] = java.util.UUID.fromString(item.moduleId) // Меняем привязку к модулю
                        }
                    }
                }
                call.respond(io.ktor.http.HttpStatusCode.OK, mapOf("message" to "Порядок сохранен"))
            }

            // === МЫ ПЕРЕНЕСЛИ ЭТО ВНУТРЬ БЛОКА route() ===

            // ОБНОВИТЬ И УДАЛИТЬ МОДУЛЬ
            put("/{courseId}/modules/{moduleId}") {
                val moduleIdStr = call.parameters["moduleId"] ?: return@put call.respond(HttpStatusCode.BadRequest)
                val moduleId = java.util.UUID.fromString(moduleIdStr)
                val request = call.receive<CreateModuleRequest>()

                transaction {
                    CourseModulesTable.update({ CourseModulesTable.id eq moduleId }) { it[title] = request.title }
                }
                call.respond(io.ktor.http.HttpStatusCode.OK, mapOf("message" to "Модуль обновлен"))
            }

            delete("/{courseId}/modules/{moduleId}") {
                val moduleIdStr = call.parameters["moduleId"] ?: return@delete call.respond(HttpStatusCode.BadRequest)
                val moduleId = java.util.UUID.fromString(moduleIdStr)

                transaction {
                    // Каскадное удаление: сначала материалы, потом разделы, потом сам модуль
                    val sectionIds = ModuleSectionsTable.select { ModuleSectionsTable.moduleId eq moduleId }.map { it[ModuleSectionsTable.id] }
                    if (sectionIds.isNotEmpty()) {
                        SectionMaterialsTable.deleteWhere { sectionId inList sectionIds }
                        ModuleSectionsTable.deleteWhere { id inList sectionIds }
                    }
                    CourseModulesTable.deleteWhere { CourseModulesTable.id eq moduleId }
                }
                call.respond(io.ktor.http.HttpStatusCode.OK, mapOf("message" to "Модуль удален"))
            }

            // ОБНОВИТЬ И УДАЛИТЬ РАЗДЕЛ
            put("/{courseId}/modules/{moduleId}/sections/{sectionId}") {
                val sectionIdStr = call.parameters["sectionId"] ?: return@put call.respond(HttpStatusCode.BadRequest)
                val sectionId = java.util.UUID.fromString(sectionIdStr)
                val request = call.receive<CreateSectionMaterialRequest>()

                transaction {
                    ModuleSectionsTable.update({ ModuleSectionsTable.id eq sectionId }) { it[title] = request.title }
                    SectionMaterialsTable.update({ SectionMaterialsTable.sectionId eq sectionId }) {
                        it[videoUrl] = request.videoUrl
                        it[contentText] = request.contentText
                    }
                }
                call.respond(io.ktor.http.HttpStatusCode.OK, mapOf("message" to "Раздел обновлен"))
            }

            delete("/{courseId}/modules/{moduleId}/sections/{sectionId}") {
                val sectionIdStr = call.parameters["sectionId"] ?: return@delete call.respond(HttpStatusCode.BadRequest)
                val sectionId = java.util.UUID.fromString(sectionIdStr)

                transaction {
                    SectionMaterialsTable.deleteWhere { SectionMaterialsTable.sectionId eq sectionId }
                    ModuleSectionsTable.deleteWhere { ModuleSectionsTable.id eq sectionId }
                }
                call.respond(io.ktor.http.HttpStatusCode.OK, mapOf("message" to "Раздел удален"))
            }

            // СОЗДАТЬ ТЕСТ И ВОПРОСЫ (Вызывается из TeacherNewTestFragment)
            post("/{courseId}/tests") {
                val courseId = UUID.fromString(call.parameters["courseId"])
                val request = call.receive<CreateTestRequest>()

                val newTestId = transaction {
                    // 1. Создаем сам тест
                    val testId = CourseTestsTable.insert {
                        it[this.courseId] = courseId
                        it[title] = request.title
                        it[passingScore] = request.passingScore
                    }[CourseTestsTable.id]

                    // 2. Добавляем вопросы
                    for (q in request.questions) {
                        val questionType = try {
                            QuestionType.valueOf(q.type.lowercase())
                        } catch (e: Exception) {
                            QuestionType.free_text // Fallback
                        }

                        val questionId = TestQuestionsTable.insert {
                            it[this.testId] = testId
                            it[type] = questionType
                            it[questionText] = q.questionText
                            it[referenceAnswer] = q.referenceAnswer
                            it[orderIndex] = q.orderIndex
                        }[TestQuestionsTable.id]

                        // 3. Добавляем варианты ответов (если есть)
                        if (q.options != null && questionType != QuestionType.free_text) {
                            for (opt in q.options!!) {
                                QuestionOptionsTable.insert {
                                    it[this.questionId] = questionId
                                    it[optionText] = opt.text
                                    it[isCorrect] = opt.isCorrect
                                    it[orderIndex] = opt.orderIndex
                                }
                            }
                        }
                    }
                    testId
                }

                call.respond(HttpStatusCode.Created, mapOf(
                    "message" to "Тест успешно сохранен",
                    "testId" to newTestId.toString()
                ))
            }

            // ПОЛУЧИТЬ ТЕСТ СО ВСЕМИ ВОПРОСАМИ (ДЛЯ РЕДАКТИРОВАНИЯ)
            get("/{courseId}/tests/{testId}") {
                val testIdStr = call.parameters["testId"] ?: return@get call.respond(HttpStatusCode.BadRequest)
                val testId = java.util.UUID.fromString(testIdStr)

                val testResponse = transaction {
                    val testRow = CourseTestsTable.select { CourseTestsTable.id eq testId }.singleOrNull()
                        ?: return@transaction null

                    val questions = TestQuestionsTable.select { TestQuestionsTable.testId eq testId }
                        .orderBy(TestQuestionsTable.orderIndex to SortOrder.ASC)
                        .map { qRow ->
                            val qId = qRow[TestQuestionsTable.id]
                            val options = QuestionOptionsTable.select { QuestionOptionsTable.questionId eq qId }
                                .orderBy(QuestionOptionsTable.orderIndex to SortOrder.ASC)
                                .map { oRow ->
                                    OptionFullResponse(
                                        id = oRow[QuestionOptionsTable.id].toString(),
                                        text = oRow[QuestionOptionsTable.optionText],
                                        isCorrect = oRow[QuestionOptionsTable.isCorrect],
                                        orderIndex = oRow[QuestionOptionsTable.orderIndex]
                                    )
                                }

                            QuestionFullResponse(
                                id = qId.toString(),
                                type = qRow[TestQuestionsTable.type].name,
                                questionText = qRow[TestQuestionsTable.questionText],
                                referenceAnswer = qRow[TestQuestionsTable.referenceAnswer],
                                orderIndex = qRow[TestQuestionsTable.orderIndex],
                                options = options
                            )
                        }

                    TestFullResponse(
                        id = testId.toString(),
                        title = testRow[CourseTestsTable.title],
                        passingScore = testRow[CourseTestsTable.passingScore],
                        questions = questions
                    )
                }

                if (testResponse != null) {
                    call.respond(HttpStatusCode.OK, testResponse)
                } else {
                    call.respond(HttpStatusCode.NotFound, mapOf("error" to "Тест не найден"))
                }
            }

            // ОБНОВИТЬ ТЕСТ И ЕГО ВОПРОСЫ
            put("/{courseId}/tests/{testId}") {
                val testIdStr = call.parameters["testId"] ?: return@put call.respond(HttpStatusCode.BadRequest)
                val testId = java.util.UUID.fromString(testIdStr)
                val request = call.receive<CreateTestRequest>()

                transaction {
                    // 1. Обновляем основные данные теста
                    CourseTestsTable.update({ CourseTestsTable.id eq testId }) {
                        it[title] = request.title
                        it[passingScore] = request.passingScore
                    }

                    // 2. Жесткое обновление: удаляем старые вопросы и ответы
                    val oldQuestionIds = TestQuestionsTable.select { TestQuestionsTable.testId eq testId }.map { it[TestQuestionsTable.id] }
                    if (oldQuestionIds.isNotEmpty()) {
                        QuestionOptionsTable.deleteWhere { questionId inList oldQuestionIds }
                        TestQuestionsTable.deleteWhere { id inList oldQuestionIds }
                    }

                    // 3. Вставляем новые
                    for (q in request.questions) {
                        val questionType = try { QuestionType.valueOf(q.type.lowercase()) } catch (e: Exception) { QuestionType.free_text }
                        val questionId = TestQuestionsTable.insert {
                            it[this.testId] = testId
                            it[type] = questionType
                            it[questionText] = q.questionText
                            it[referenceAnswer] = q.referenceAnswer
                            it[orderIndex] = q.orderIndex
                        }[TestQuestionsTable.id]

                        if (q.options != null && questionType != QuestionType.free_text) {
                            for (opt in q.options!!) {
                                QuestionOptionsTable.insert {
                                    it[this.questionId] = questionId
                                    it[optionText] = opt.text
                                    it[isCorrect] = opt.isCorrect
                                    it[orderIndex] = opt.orderIndex
                                }
                            }
                        }
                    }
                }
                call.respond(HttpStatusCode.OK, mapOf("message" to "Тест обновлен", "testId" to testId.toString()))
            }

            // СОХРАНИТЬ НАСТРОЙКИ И ОПУБЛИКОВАТЬ ТЕСТ
            put("/{courseId}/tests/{testId}/publish") {
                val testIdStr = call.parameters["testId"] ?: return@put call.respond(HttpStatusCode.BadRequest)
                val testId = java.util.UUID.fromString(testIdStr)
                val request = call.receive<PublishTestRequest>()

                transaction {
                    // 1. Достаем название теста и текущий sectionId
                    val testRecord = CourseTestsTable.select { CourseTestsTable.id eq testId }.single()
                    val testTitle = testRecord[CourseTestsTable.title]
                    val existingSectionId = testRecord[CourseTestsTable.sectionId]

                    val targetModuleId = java.util.UUID.fromString(request.moduleId)
                    val finalSectionId: java.util.UUID

                    if (existingSectionId != null) {
                        // Тест уже имеет секцию -> просто обновляем её (например, если сменили модуль)
                        ModuleSectionsTable.update({ ModuleSectionsTable.id eq existingSectionId }) {
                            it[moduleId] = targetModuleId
                            it[title] = testTitle
                        }
                        finalSectionId = existingSectionId
                    } else {
                        // Новый тест -> создаем секцию
                        finalSectionId = ModuleSectionsTable.insert {
                            it[moduleId] = targetModuleId
                            it[title] = testTitle
                            it[type] = SectionType.test
                            it[orderIndex] = 999
                        }[ModuleSectionsTable.id]
                    }

                    // 2. Обновляем настройки теста
                    CourseTestsTable.update({ CourseTestsTable.id eq testId }) {
                        it[timeLimitMinutes] = request.timeLimitMinutes
                        it[maxAttempts] = request.maxAttempts
                        it[showCorrectAnswers] = request.showCorrectAnswers
                        it[showScore] = request.showScore
                        it[shuffleQuestions] = request.shuffleQuestions
                        it[shuffleOptions] = request.shuffleOptions
                        it[sectionId] = finalSectionId
                        it[isFinalExam] = request.isFinalExam
                    }
                }
                call.respond(io.ktor.http.HttpStatusCode.OK, mapOf("message" to "Тест опубликован"))
            }

            // ПОЛУЧИТЬ СПИСОК УЧАСТНИКОВ КУРСА
            get("/{courseId}/participants") {
                val courseId = java.util.UUID.fromString(call.parameters["courseId"])

                val participants = transaction {
                    // Ищем всех студентов, записанных на курс
                    val enrollments = EnrollmentsTable.select { EnrollmentsTable.courseId eq courseId }.toList()

                    enrollments.mapNotNull { enrollmentRow ->
                        val studentId = enrollmentRow[EnrollmentsTable.studentId]
                        val enrollmentId = enrollmentRow[EnrollmentsTable.id]

                        // Достаем инфу о студенте
                        val userRow = UsersTable.select { UsersTable.id eq studentId }.singleOrNull()
                        if (userRow != null) {
                            // Считаем средний балл по всем пройденным тестам в этом курсе
                            val testResults = TestResultsTable.select { TestResultsTable.enrollmentId eq enrollmentId }.toList()
                            val avgScore = if (testResults.isNotEmpty()) {
                                testResults.map { it[TestResultsTable.score] }.average()
                            } else {
                                0.0
                            }

                            CourseParticipantResponse(
                                userId = studentId.toString(),
                                firstName = userRow[UsersTable.name],
                                lastName = userRow[UsersTable.surname],
                                averageScore = avgScore
                            )
                        } else null
                    }
                }
                call.respond(HttpStatusCode.OK, participants)
            }

            // ИСКЛЮЧИТЬ СТУДЕНТА ИЗ КУРСА
            delete("/{courseId}/participants/{userId}") {
                val courseId = java.util.UUID.fromString(call.parameters["courseId"])
                val userId = java.util.UUID.fromString(call.parameters["userId"])

                transaction {
                    EnrollmentsTable.deleteWhere {
                        (EnrollmentsTable.courseId eq courseId) and (EnrollmentsTable.studentId eq userId)
                    }
                }
                call.respond(HttpStatusCode.OK, mapOf("message" to "Студент исключен из курса"))
            }

        } // <--- КОНЕЦ БЛОКА route("/api/organizations/{orgId}/courses")
    }
}