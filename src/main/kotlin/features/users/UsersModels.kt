package features.users

import kotlinx.serialization.Serializable
import org.jetbrains.exposed.sql.Table

// 1. То, что улетает в Android (Наш красивый JSON)
data class UserResponse(
    val id: String,
    val email: String,
    val fullName: String,
    val firstName: String? = null, // Добавили имя со значением по умолчанию
    val lastName: String? = null,
    val position: String,
    val globalRole: String,
    val uiMode: String,
    val cityId: String?
)

@Serializable
data class UserUpdateRequest(
    val firstName: String? = null,
    val lastName: String? = null,
    val email: String? = null,
    val role: String? = null
)

// 2. Описание реальной таблицы в PostgreSQL (Exposed)
object UsersTable : Table("users") {
    val id = uuid("id")
    val email = varchar("email", 255)
    val passwordHash = varchar("password_hash", 255) // Пароль в JSON не отдаем!
    val name = varchar("name", 255)
    val surname = varchar("surname", 255)
    val patronymic = varchar("patronymic", 255).nullable()
    val phone = varchar("phone", 50).nullable()
    val position = varchar("position", 255)
    val globalRole = customEnumeration(
        name = "global_role", // Имя колонки в БД
        sql = "global_role_type", // Имя твоего кастомного типа (ENUM) в PostgreSQL
        fromDb = { value -> GlobalRole.valueOf(value.toString()) }, // Читаем из базы
        toDb = { PGEnum("global_role_type", it) } // Пишем в базу
    ).default(GlobalRole.user)
    val cityId = uuid("city_id").nullable()
    val uiMode = varchar("ui_mode", 50).default("student")

    override val primaryKey = PrimaryKey(id)
}

// Enums from BD
enum class GlobalRole {
    user, admin_level_2, super_admin
}
