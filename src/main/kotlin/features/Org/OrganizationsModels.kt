package features.organizations // Или оставь features.admin, если пишешь в AdminModels.kt

import features.users.PGEnum
import org.jetbrains.exposed.sql.Table
import org.jetbrains.exposed.sql.javatime.datetime
import kotlinx.serialization.Serializable

// 1. Описываем ENUM'ы, которые мы создали в БД
enum class OrgType { private, public }
enum class OrgStatus { active, inactive }
enum class LocalRole { teacher, local_admin }

// Модель для ответа (то, что Android получит при запросе списка организаций)
@Serializable
data class OrganizationResponse(
    val id: String,
    val name: String,
    val type: String, // "private" или "public"
    val address: String?,
    val cityName: String?, // Будем джойнить таблицу городов и отдавать сразу название
    val status: String,    // "active" или "inactive"
    val localAdminEmail: String?, // Будем искать админа в organization_members
    val participantsCount: Int // Заглушка, позже прикрутим подсчет
)

// Модель для создания новой организации (то, что пришлет Android)
@Serializable
data class CreateOrganizationRequest(
    val name: String,
    val type: String,
    val cityName: String,
    val address: String?,
    val localAdminEmail: String? // Если пусто - орга будет inactive
)

// Модель для обновления организации
@Serializable
data class UpdateOrganizationRequest(
    val name: String?,
    val type: String?,
    val cityName: String?,
    val address: String?,
    val localAdminEmail: String?
)

// 2. Описываем таблицу Organizations
object OrganizationsTable : Table("organizations") {
    // В БД у нас id генерируется через gen_random_uuid(), поэтому ставим autoGenerate()
    val id = uuid("id").autoGenerate()

    val name = varchar("name", 255)

    // Подключаем кастомный тип org_type
    val type = customEnumeration(
        name = "type",
        sql = "org_type",
        fromDb = { OrgType.valueOf(it.toString()) },
        toDb = { PGEnum("org_type", it) }
    ).default(OrgType.public)

    val address = text("address").nullable()

    // Внешний ключ на таблицу cities. Если город удалят, тут станет null
    val cityId = uuid("city_id").references(features.auth.CitiesTable.id).nullable()

    // Подключаем наш новый статус
    val status = customEnumeration(
        name = "status",
        sql = "org_status_type",
        fromDb = { OrgStatus.valueOf(it.toString()) },
        toDb = { PGEnum("org_status_type", it) }
    ).default(OrgStatus.inactive)

    val createdAt = datetime("created_at").defaultExpression(org.jetbrains.exposed.sql.javatime.CurrentDateTime)

    override val primaryKey = PrimaryKey(id)
}

// Таблица: Участники организации (Связь локальных админов и преподов со школами)
// Таблица: Участники организации (Связь локальных админов и преподов со школами)
object OrganizationMembersTable : org.jetbrains.exposed.sql.Table("organization_members") {
    val userId = uuid("user_id").references(features.users.UsersTable.id)
    val organizationId = uuid("organization_id").references(OrganizationsTable.id)

    // Используем правильный ENUM
    val orgRole = customEnumeration(
        name = "org_role",
        sql = "local_role_type",
        fromDb = { LocalRole.valueOf(it.toString()) },
        toDb = { features.users.PGEnum("local_role_type", it) }
    )

    override val primaryKey = PrimaryKey(userId, organizationId)
}

@Serializable
data class MemberResponse(
    val id: String,
    val email: String,
    val role: String,
    val uiMode: String,
    val lastName: String,
    val firstName: String,
    val middleName: String?
)

@Serializable
data class AddMemberRequest(
    val email: String,
    val role: String // "teacher" или "local_admin"
)

@Serializable
data class DashboardStatsResponse(
    val totalUsers: Long,
    val totalOrganizations: Long
)

@Serializable
data class ChartDataResponse(val month: String, val count: Float)

@Serializable
data class RequestsChartResponse(val day: String, val count: Float)

