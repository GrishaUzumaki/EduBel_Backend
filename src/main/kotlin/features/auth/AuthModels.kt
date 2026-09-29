package features.auth

import features.users.UsersTable
import org.jetbrains.exposed.sql.Table
import kotlinx.serialization.Serializable

//Аннотация @Serializable обязательна — она позволяет Ktor автоматически превращать входящий JSON от Retrofit в объекты Kotlin.
@Serializable
data class LoginRequest(
    val email: String,
    val password: String
)

@Serializable
data class LoginResponse(
    val token: String,
    val role: String
)

// JSON от Android при нажатии кнопки "Запросить права"
data class RoleRequestPayload(
    val userId: String,
    val requestedRole: String // Например, "GLOBAL ADMIN"
)

// JSON, который мы ждем от Android при регистрации
data class RegisterRequest(
    val email: String,
    val passwordHash: String, // Пока принимаем как есть, позже прикрутим шифрование
    val name: String,
    val surname: String,
    val patronymic: String?,
    val phone: String?,
    val position: String,     // Обязательная должность из твоей новой логики
    val cityId: String?       // Если город выбран
)

// JSON от Супер-админа для одобрения заявки
data class ApproveRolePayload(
    val requestId: String,    // ID заявки из очереди
    val superAdminId: String  // ID Супер-админа, который нажал кнопку
)

// Таблица кодов для будущей логики повышения прав
object AdminCodesTable : Table("admin_codes") {
    val id = uuid("id")
    val codeString = varchar("code_string", 50)
    val status = varchar("status", 20).default("available")
    val createdBy = uuid("created_by").references(UsersTable.id).nullable()
    val usedBy = uuid("used_by").references(UsersTable.id).nullable()

    override val primaryKey = PrimaryKey(id)
}

// Описание таблицы заявок
object RoleRequestsTable : Table("role_requests") {
    val id = uuid("id")
    val userId = uuid("user_id").references(UsersTable.id)
    val requestedRole = varchar("requested_role", 50)
    val inviteCodeId = uuid("invite_code_id").references(AdminCodesTable.id).nullable()

    // В БД это ENUM, но читаем и пишем как текст
    val status = varchar("status", 20).default("pending")

    override val primaryKey = PrimaryKey(id)
}
