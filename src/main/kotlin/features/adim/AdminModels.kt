package features.admin

import features.organizations.OrganizationsTable
import features.users.UsersTable
import features.users.PGEnum
import kotlinx.serialization.Serializable
import org.jetbrains.exposed.sql.Table
import org.jetbrains.exposed.sql.javatime.datetime

// ENUM-ы из бд
enum class RequestStatus { pending, approved, rejected }
enum class CodeStatus { available, used }

// Таблица кодов
object AdminCodesTable : Table("admin_codes") {
    val id = uuid("id").autoGenerate()
    val codeString = varchar("code_string", 50).uniqueIndex()

    val codeStatus = customEnumeration(
        name = "code_status",
        sql = "code_status_type",
        fromDb = { CodeStatus.valueOf(it.toString()) },
        toDb = { PGEnum("code_status_type", it) }
    ).default(CodeStatus.available)

    val createdBy = uuid("created_by").references(UsersTable.id).nullable()
    val usedBy = uuid("used_by").references(UsersTable.id).nullable()
    val createdAt = datetime("created_at").defaultExpression(org.jetbrains.exposed.sql.javatime.CurrentDateTime)

    override val primaryKey = PrimaryKey(id)
}

// Таблица заявок
object RoleRequestsTable : Table("role_requests") {
    val id = uuid("id").autoGenerate()
    val userId = uuid("user_id").references(UsersTable.id)
    val requestedRole = varchar("requested_role", 50)
    val inviteCodeId = uuid("invite_code_id").references(AdminCodesTable.id).nullable()
    val organizationId = uuid("organization_id").references(OrganizationsTable.id).nullable()
    val createdAt = datetime("created_at")

    val status = customEnumeration(
        name = "status",
        sql = "request_status_type",
        fromDb = { RequestStatus.valueOf(it.toString()) },
        toDb = { PGEnum("request_status_type", it) }
    ).default(RequestStatus.pending)

    override val primaryKey = PrimaryKey(id)
}

// Модель для отправки JSON на Android (для адаптера)
@kotlinx.serialization.Serializable
data class RoleRequestResponse(
    val id: String,
    val userName: String,
    val userEmail: String,
    val userPosition: String,
    val requestedRole: String
)

@kotlinx.serialization.Serializable
data class InviteCodeHistoryResponse(
    val code: String,
    val status: String,        // "available" или "used"
    val senderName: String,
    val receiverName: String?, // Может быть null, если код еще никто не активировал
    val createdAt: String      // Отформатированная дата
)

@Serializable
data class CreateUserRequest(
    val firstName: String,
    val lastName: String,
    val email: String,
    val uiMode: String = "student",
    val role: String? = null
    // Сюда можно будет добавить phone, position и т.д.
)

@Serializable
data class UpdateUserRequest(
    val firstName: String,
    val lastName: String,
    val email: String,
    val role: String? = null
    // Сюда тоже можно будет добавить phone, position и роль
)

@Serializable
data class PendingRequestResponse(
    val requestId: String,
    val fullName: String,
    val email: String,
    val position: String,
    val organizationName: String,
    val requestedRole: String
)



