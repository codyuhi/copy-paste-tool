package online.codyuhi.copypastetool.data.model

import kotlinx.serialization.Serializable

@Serializable
data class CopyButton(
    val buttonName: String,
    val pasteValue: String,
    val id: String = "",
)

@Serializable
data class CopySection(
    val sectionName: String,
    val sectionButtons: List<CopyButton> = emptyList(),
    val id: String = "",
)

@Serializable
data class FavoriteButton(
    val buttonName: String,
    val pasteValue: String,
    val sectionId: Int = 0,
    val buttonId: Int = 0,
    val snippetId: String = "",
)

@Serializable
data class UserDataPayload(
    val sections: List<CopySection> = emptyList(),
    val favorites: List<FavoriteButton> = emptyList(),
    val updatedAt: String? = null,
    val revision: Long? = null,
)

/** [baseRevision] and [base] describe the server state the sent data is based on. */
@Serializable
data class PutDataRequest(
    val sections: List<CopySection>,
    val favorites: List<FavoriteButton>,
    val baseRevision: Long,
    val base: UserDataPayload?,
)

/** A trashed snippet or section, or an earlier version of a snippet. */
@Serializable
data class HistoryItem(
    val id: String,
    val kind: String,
    val sectionName: String,
    val snippets: List<CopyButton>,
    val createdAt: String,
    val expiresAt: String,
) {
    val isSection: Boolean get() = kind == "section"
    val isVersion: Boolean get() = kind == "version"
    val title: String get() = if (isSection) sectionName else snippets.first().buttonName
}

@Serializable
data class HistoryItems(val items: List<HistoryItem>)

@Serializable
data class User(
    val id: String,
    val username: String,
    val isAdmin: Boolean = false,
    val createdAt: String? = null,
    val updatedAt: String? = null,
)

@Serializable
data class LoginRequest(
    val username: String,
    val password: String,
)

@Serializable
data class RegisterRequest(
    val username: String,
    val password: String,
    val initialSections: List<CopySection> = emptyList(),
    val initialFavorites: List<FavoriteButton> = emptyList(),
)

@Serializable
data class AuthResponse(
    val token: String,
    val user: User,
)

@Serializable
data class GenericResponse(
    val success: Boolean = true,
    val message: String? = null,
    val error: String? = null,
    val updatedAt: String? = null,
)
