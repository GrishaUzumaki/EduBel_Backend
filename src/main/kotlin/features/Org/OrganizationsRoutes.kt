package features.organizations

import features.admin.RoleRequestsTable
import features.auth.CitiesTable
import features.users.UsersTable
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.UUID

import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.transactions.transaction
import java.time.LocalDateTime
import java.time.format.TextStyle
import java.util.Locale
import java.time.temporal.ChronoUnit

fun Application.organizationsRoutes() {
    routing {

        // === 1. СОЗДАНИЕ ОРГАНИЗАЦИИ ===
        post("/api/organizations") {
            val request = call.receive<CreateOrganizationRequest>()

            val newOrgId = UUID.randomUUID()

            transaction {
                // 1. Ищем или создаем город (как при регистрации)
                var resolvedCityId: UUID? = null
                if (request.cityName.isNotBlank()) {
                    val existingCity = CitiesTable.select { CitiesTable.name eq request.cityName }.singleOrNull()
                    if (existingCity != null) {
                        resolvedCityId = existingCity[CitiesTable.id]
                    } else {
                        resolvedCityId = UUID.randomUUID()
                        CitiesTable.insert {
                            it[id] = resolvedCityId
                            it[name] = request.cityName
                            // region пока оставляем пустым или передаем, если нужно
                        }
                    }
                }

                // 2. Ищем будущего локального админа по Email
                var adminUserId: UUID? = null
                if (!request.localAdminEmail.isNullOrBlank()) {
                    val adminRow = UsersTable.select { UsersTable.email eq request.localAdminEmail }.singleOrNull()
                    if (adminRow != null) {
                        adminUserId = adminRow[UsersTable.id]
                    }
                }

                // 3. Создаем саму организацию
                OrganizationsTable.insert {
                    it[id] = newOrgId
                    it[name] = request.name
                    it[type] = OrgType.valueOf(request.type) // "private" или "public"
                    it[address] = request.address
                    if (resolvedCityId != null) it[cityId] = resolvedCityId

                    // МАГИЯ СТАТУСОВ: Если админ найден — активна, иначе — неактивна
                    it[status] = if (adminUserId != null) OrgStatus.active else OrgStatus.inactive
                }

                // 4. Если админ есть — привязываем его к организации
                if (adminUserId != null) {
                    OrganizationMembersTable.insert {
                        it[userId] = adminUserId
                        it[organizationId] = newOrgId
                        it[orgRole] = LocalRole.local_admin
                        // Тут указываем ENUM для local_admin, зависит от того как ты его назвал
                        // it[orgRole] = ...
                    }

                    // Заодно обновляем uiMode юзеру, чтобы он стал Local Admin
                    UsersTable.update({ UsersTable.id eq adminUserId }) {
                        it[uiMode] = "local_admin"
                    }
                }
            }

            call.respond(HttpStatusCode.Created, mapOf(
                "message" to "Организация успешно создана!",
                "organizationId" to newOrgId.toString()
            ))
        }

        // === 2. ПОЛУЧЕНИЕ СПИСКА ОРГАНИЗАЦИЙ ===
        get("/api/organizations") {
            val orgsList = transaction {
                (OrganizationsTable leftJoin CitiesTable)
                    .selectAll()
                    .map { row ->
                        val orgId = row[OrganizationsTable.id]

                        // 1. Ищем email локального админа для этой организации
                        val adminEmail = (OrganizationMembersTable innerJoin UsersTable)
                            .select {
                                (OrganizationMembersTable.organizationId eq orgId) and
                                        (OrganizationMembersTable.orgRole eq LocalRole.local_admin)
                            }
                            .map { it[UsersTable.email] }
                            .firstOrNull()

                        // 2. Считаем реальное количество участников (всех: и админов, и учителей)
                        val pCount = OrganizationMembersTable
                            .select { OrganizationMembersTable.organizationId eq orgId }
                            .count().toInt()

                        OrganizationResponse(
                            id = orgId.toString(),
                            name = row[OrganizationsTable.name],
                            type = row[OrganizationsTable.type].name,
                            address = row[OrganizationsTable.address],
                            cityName = row[CitiesTable.name],
                            status = row[OrganizationsTable.status].name, // "active" или "inactive"
                            localAdminEmail = adminEmail, // ТЕПЕРЬ ТУТ РЕАЛЬНЫЙ EMAIL
                            participantsCount = pCount    // ТЕПЕРЬ ТУТ РЕАЛЬНАЯ ЦИФРА
                        )
                    }
            }

            call.respond(HttpStatusCode.OK, orgsList)
        }

        // === 3. ОБНОВЛЕНИЕ ОРГАНИЗАЦИИ (PUT) ===
        put("/api/organizations/{id}") {
            val orgIdStr = call.parameters["id"]
            if (orgIdStr == null) {
                call.respond(HttpStatusCode.BadRequest, mapOf("error" to "ID организации не передан"))
                return@put
            }

            val request = call.receive<UpdateOrganizationRequest>()
            val orgId = UUID.fromString(orgIdStr)

            transaction {
                // 1. Ищем или создаем город, если он изменился
                var resolvedCityId: UUID? = null
                if (!request.cityName.isNullOrBlank()) {
                    val existingCity = CitiesTable.select { CitiesTable.name eq request.cityName }.singleOrNull()
                    if (existingCity != null) {
                        resolvedCityId = existingCity[CitiesTable.id]
                    } else {
                        resolvedCityId = UUID.randomUUID()
                        CitiesTable.insert {
                            it[id] = resolvedCityId
                            it[name] = request.cityName
                        }
                    }
                }

                // 2. Ищем нового админа, если почта передана
                var adminUserId: UUID? = null
                if (!request.localAdminEmail.isNullOrBlank()) {
                    val adminRow = UsersTable.select { UsersTable.email eq request.localAdminEmail }.singleOrNull()
                    if (adminRow != null) {
                        adminUserId = adminRow[UsersTable.id]
                    }
                }

                // 3. Обновляем саму организацию
                OrganizationsTable.update({ OrganizationsTable.id eq orgId }) {
                    if (request.name != null) it[name] = request.name
                    if (request.type != null) it[type] = OrgType.valueOf(request.type)
                    if (request.address != null) it[address] = request.address
                    if (resolvedCityId != null) it[cityId] = resolvedCityId

                    // Обновляем статус: есть админ -> активна, нет -> неактивна
                    it[status] = if (adminUserId != null) OrgStatus.active else OrgStatus.inactive
                }

                // 4. Обновляем связь с админом (удаляем старых, ставим нового)
                OrganizationMembersTable.deleteWhere { organizationId eq orgId }
                if (adminUserId != null) {
                    OrganizationMembersTable.insert {
                        it[userId] = adminUserId
                        it[organizationId] = orgId
                        it[orgRole] = LocalRole.local_admin
                        // it[orgRole] = ... (здесь твой ENUM для локального админа)
                    }
                    UsersTable.update({ UsersTable.id eq adminUserId }) {
                        it[uiMode] = "local_admin"
                    }
                }
            }

            call.respond(HttpStatusCode.OK, mapOf("message" to "Организация успешно обновлена"))
        }

        // === 4. УДАЛЕНИЕ ОРГАНИЗАЦИИ (DELETE) ===
        delete("/api/organizations/{id}") {
            val orgIdStr = call.parameters["id"]
            if (orgIdStr == null) {
                call.respond(HttpStatusCode.BadRequest, mapOf("error" to "ID организации не передан"))
                return@delete
            }

            val orgId = UUID.fromString(orgIdStr)
            transaction {
                OrganizationsTable.deleteWhere { OrganizationsTable.id eq orgId }
            }

            call.respond(HttpStatusCode.OK, mapOf("message" to "Организация удалена"))
        }

        // === 5. ПОЛУЧЕНИЕ СПИСКА УЧАСТНИКОВ ОРГАНИЗАЦИИ ===
        get("/api/organizations/{id}/members") {
            val orgIdStr = call.parameters["id"]
            if (orgIdStr == null) {
                call.respond(HttpStatusCode.BadRequest, mapOf("error" to "ID организации не передан"))
                return@get
            }

            val orgId = UUID.fromString(orgIdStr)

            val membersList = transaction {
                // Джойним таблицу связей с таблицей пользователей
                (OrganizationMembersTable innerJoin UsersTable)
                    .select { OrganizationMembersTable.organizationId eq orgId }
                    .map { row ->
                        // Склеиваем ФИО в одну строку, как того ждет Android
                        // ... (код внутри map { row -> )
                        val surname = row[UsersTable.surname]
                        val name = row[UsersTable.name]
                        val patronymic = row[UsersTable.patronymic] ?: ""
                        val fullName = "$surname $name $patronymic".trim()

                        // Отдаем расширенный UserResponse
                        features.users.UserResponse(
                            id = row[UsersTable.id].toString(),
                            email = row[UsersTable.email],
                            fullName = fullName,
                            firstName = name,       // <--- ПЕРЕДАЕМ ИМЯ
                            lastName = surname,     // <--- ПЕРЕДАЕМ ФАМИЛИЮ
                            position = row[UsersTable.position],
                            globalRole = row[UsersTable.globalRole].name,
                            uiMode = row[UsersTable.uiMode],
                            cityId = row[UsersTable.cityId]?.toString()
                        )
                    }
            }

            call.respond(HttpStatusCode.OK, membersList)
        }

        // === 6. ДОБАВЛЕНИЕ УЧАСТНИКА В ОРГАНИЗАЦИЮ ===
        post("/api/organizations/{id}/members") {
            val orgIdStr = call.parameters["id"]
            if (orgIdStr == null) {
                call.respond(HttpStatusCode.BadRequest, mapOf("error" to "ID не передан"))
                return@post
            }

            val request = call.receive<AddMemberRequest>()
            val orgId = UUID.fromString(orgIdStr)

            val success = transaction {
                // Ищем юзера по email
                val user = UsersTable.select { UsersTable.email eq request.email }.singleOrNull()
                if (user == null) return@transaction false

                val newUserId = user[UsersTable.id]

                // Добавляем в таблицу связей
                OrganizationMembersTable.insert {
                    it[organizationId] = orgId
                    it[userId] = newUserId
                    it[orgRole] = LocalRole.valueOf(request.role)
                }

                // Если добавили админа, обновляем ему uiMode
                if (request.role == "local_admin") {
                    UsersTable.update({ UsersTable.id eq newUserId }) {
                        it[uiMode] = "local_admin"
                    }
                }
                true
            }

            if (success) {
                call.respond(HttpStatusCode.OK, mapOf("message" to "Участник добавлен"))
            } else {
                call.respond(HttpStatusCode.NotFound, mapOf("error" to "Пользователь с таким email не найден"))
            }
        }

        // === 7. УДАЛЕНИЕ УЧАСТНИКА ИЗ ОРГАНИЗАЦИИ ===
        delete("/api/organizations/{orgId}/members/{userId}") {
            val orgIdStr = call.parameters["orgId"]
            val userIdStr = call.parameters["userId"]

            if (orgIdStr == null || userIdStr == null) {
                call.respond(HttpStatusCode.BadRequest, mapOf("error" to "ID не переданы"))
                return@delete
            }

            val orgId = UUID.fromString(orgIdStr)
            val uId = UUID.fromString(userIdStr)

            transaction {
                OrganizationMembersTable.deleteWhere {
                    (organizationId eq orgId) and (userId eq uId)
                }
            }

            call.respond(HttpStatusCode.OK, mapOf("message" to "Участник успешно удален"))
        }

        // === 8. ПОЛУЧИТЬ ТОЛЬКО АКТИВНЫЕ ОРГАНИЗАЦИИ (Для выпадающего списка) ===
        get("/api/organizations/active") {
            val activeOrgs = transaction {
                OrganizationsTable
                    .selectAll()
                    .map { row ->
                        mapOf(
                            "id" to row[OrganizationsTable.id].toString(),
                            "name" to row[OrganizationsTable.name]
                        )
                    }
            }
            call.respond(HttpStatusCode.OK, activeOrgs)
        }

        get("/api/dashboard/stats") {
            val stats = transaction {
                // Считаем количество записей в таблицах
                val usersCount = UsersTable.selectAll().count()
                val orgsCount = OrganizationsTable.selectAll().count()

                DashboardStatsResponse(usersCount, orgsCount)
            }
            call.respond(HttpStatusCode.OK, stats)
        }

        // 1. Реальный график ОРГАНИЗАЦИЙ (за последние 6 месяцев)
        get("/api/dashboard/chart") {
            val chartData = transaction {
                val sixMonthsAgo = LocalDateTime.now().minusMonths(5).withDayOfMonth(1).withHour(0)

                // Достаем даты создания всех организаций за последние полгода
                val dates = OrganizationsTable
                    .select { OrganizationsTable.createdAt greaterEq sixMonthsAgo }
                    .map { it[OrganizationsTable.createdAt] }

                // Группируем по месяцам
                val groupedByMonth = dates.groupBy { it.month }

                // Формируем красивый список для графика (от старого месяца к новому)
                val result = mutableListOf<ChartDataResponse>()
                for (i in 5 downTo 0) {
                    val targetMonth = LocalDateTime.now().minusMonths(i.toLong()).month
                    // Получаем короткое название месяца на русском (Янв, Фев и тд)
                    val monthName = targetMonth.getDisplayName(TextStyle.SHORT, Locale("ru", "RU")).replaceFirstChar { it.uppercase() }
                    val count = groupedByMonth[targetMonth]?.size?.toFloat() ?: 0f

                    result.add(ChartDataResponse(monthName, count))
                }
                result
            }
            call.respond(HttpStatusCode.OK, chartData)
        }

        // 2. Реальный график ЗАЯВОК (за последние 7 дней)
        get("/api/dashboard/requests") {
            val requestsData = transaction {
                val sevenDaysAgo = LocalDateTime.now().minusDays(6).withHour(0).withMinute(0)

                // Достаем даты создания заявок из таблицы role_requests
                val dates = RoleRequestsTable
                    .select { RoleRequestsTable.createdAt greaterEq sevenDaysAgo }
                    .map { it[RoleRequestsTable.createdAt] }

                // Группируем по дню года (чтобы разделить разные дни)
                val groupedByDay = dates.groupBy { it.toLocalDate() }

                val result = mutableListOf<RequestsChartResponse>()
                // Проходимся по последним 7 дням по порядку
                for (i in 6 downTo 0) {
                    val targetDate = LocalDateTime.now().minusDays(i.toLong()).toLocalDate()
                    // Получаем короткое название дня недели (Пн, Вт...)
                    val dayName = targetDate.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale("ru", "RU")).replaceFirstChar { it.uppercase() }
                    val count = groupedByDay[targetDate]?.size?.toFloat() ?: 0f

                    result.add(RequestsChartResponse(dayName, count))
                }
                result
            }
            call.respond(HttpStatusCode.OK, requestsData)
        }

        post("/api/organizations/requests") {
            val request = call.receive<features.auth.RoleRequestPayload>()

            transaction {
                features.admin.RoleRequestsTable.insert {
                    it[userId] = java.util.UUID.fromString(request.userId)
                    it[requestedRole] = request.requestedRole
                    if (!request.organizationId.isNullOrBlank()) {
                        it[organizationId] = java.util.UUID.fromString(request.organizationId)
                    }
                }
            }
            call.respond(io.ktor.http.HttpStatusCode.OK, mapOf("message" to "Заявка отправлена"))
        }

        // 1. Получить заявки учителей в конкретную организацию
        get("/api/organizations/{orgId}/requests") {
            val orgId = java.util.UUID.fromString(call.parameters["orgId"])
            val requests = transaction {
                (features.admin.RoleRequestsTable innerJoin features.users.UsersTable)
                    .select {
                        (features.admin.RoleRequestsTable.organizationId eq orgId) and
                                (features.admin.RoleRequestsTable.status eq features.admin.RequestStatus.pending) and
                                (features.admin.RoleRequestsTable.requestedRole eq "teacher")
                    }.map { row ->
                        mapOf(
                            "id" to row[features.admin.RoleRequestsTable.id].toString(),
                            "userId" to row[features.users.UsersTable.id].toString(),
                            "userName" to "${row[features.users.UsersTable.surname]} ${row[features.users.UsersTable.name]}",
                            "requestedRole" to row[features.admin.RoleRequestsTable.requestedRole]
                        )
                    }
            }
            call.respond(io.ktor.http.HttpStatusCode.OK, requests)
        }

        // 2. Одобрить заявку учителя
        post("/api/organizations/{orgId}/requests/{reqId}/approve") {
            val orgId = java.util.UUID.fromString(call.parameters["orgId"])
            val reqId = java.util.UUID.fromString(call.parameters["reqId"])

            transaction {
                // Меняем статус заявки
                features.admin.RoleRequestsTable.update({ features.admin.RoleRequestsTable.id eq reqId }) {
                    it[status] = features.admin.RequestStatus.approved
                }

                // Достаем userId из одобренной заявки
                val userId = features.admin.RoleRequestsTable
                    .select { features.admin.RoleRequestsTable.id eq reqId }
                    .single()[features.admin.RoleRequestsTable.userId]

                // Добавляем преподавателя в школу
                OrganizationMembersTable.insertIgnore {
                    it[organizationId] = orgId
                    it[this.userId] = userId
                    it[orgRole] = LocalRole.teacher
                }

                // === ВОТ ЗДЕСЬ МЕНЯЕМ UI_MODE НА УЧИТЕЛЯ ===
                features.users.UsersTable.update({ features.users.UsersTable.id eq userId }) {
                    it[uiMode] = "teacher"
                }
            }
            call.respond(io.ktor.http.HttpStatusCode.OK, mapOf("message" to "Преподаватель успешно принят"))
        }

        post("/api/organizations/{orgId}/requests/{reqId}/reject") {
            val reqId = java.util.UUID.fromString(call.parameters["reqId"])
            transaction {
                features.admin.RoleRequestsTable.update({ features.admin.RoleRequestsTable.id eq reqId }) {
                    it[status] = features.admin.RequestStatus.rejected
                }
            }
            call.respond(io.ktor.http.HttpStatusCode.OK, mapOf("message" to "Заявка отклонена"))
        }


    }
}
