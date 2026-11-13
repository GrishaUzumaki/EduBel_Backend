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
    val userId: String,
    val role: String,
    val name: String? = null,
    val surname: String? = null,
    val requestStatus: String? = null, // Может быть null, если юзер ничего не запрашивал
    val uiMode: String? = null,
    val organizationId: String? = null,
    val organizationName: String? = null
)

@Serializable
data class RegisterRequest(
    val name: String,
    val surname: String,
    val patronymic: String,
    val position: String,
    val email: String,
    val password: String,
    val phone: String,
    val cityName: String,   // ДОБАВЛЕНО
    val regionName: String, // <- Добавили город обратно как текст
    val uiMode: String = "student",
    val requestedRole: String
)

// JSON от Android при нажатии кнопки "Запросить права"
data class RoleRequestPayload(
    val userId: String,
    val requestedRole: String, // Например, "GLOBAL ADMIN"
    val organizationId: String? = null
)

// JSON от Супер-админа для одобрения заявки
data class ApproveRolePayload(
    val requestId: String,    // ID заявки из очереди
    val superAdminId: String  // ID Супер-админа, который нажал кнопку
)

// Table City like at DB
object CitiesTable : Table("cities") {
    // Названия колонок должны строго совпадать с теми, что мы писали в SQL
    val id = uuid("id")
    val name = varchar("name", 255)
    val region = varchar("region", 255).nullable() // Область может быть пустой

    // Указываем, какая колонка является первичным ключом
    override val primaryKey = PrimaryKey(id)
}

// Таблица кодов для будущей логики повышения прав
object AdminCodesTable : Table("admin_codes") {
    val id = uuid("id")
    val codeString = varchar("code_string", 50)
    val status = varchar("status", 20).default("available")
    val createdBy = uuid("created_by").references(UsersTable.id).nullable()
    val usedBy = uuid("used_by").references(UsersTable.id).nullable()

    override val primaryKey = PrimaryKey(id)
}

