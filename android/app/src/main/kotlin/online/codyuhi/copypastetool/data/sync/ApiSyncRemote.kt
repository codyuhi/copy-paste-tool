package online.codyuhi.copypastetool.data.sync

import online.codyuhi.copypastetool.data.api.CopyPasteApi
import online.codyuhi.copypastetool.data.model.PutDataRequest
import online.codyuhi.copypastetool.data.model.UserDataPayload
import retrofit2.Response
import java.io.IOException

class SyncHttpException(val code: Int) : IOException("HTTP $code")

class ApiSyncRemote(
    private val api: CopyPasteApi,
    private val authHeader: String,
) : SyncRemote {
    override suspend fun fetch(): UserDataPayload = api.getData(authHeader).bodyOrThrow()

    override suspend fun save(local: UserDataPayload, revision: Long, base: UserDataPayload?): UserDataPayload =
        api.putData(
            authHeader,
            PutDataRequest(
                sections = local.sections,
                favorites = local.favorites,
                baseRevision = revision,
                base = base
            )
        ).bodyOrThrow()

    private fun Response<UserDataPayload>.bodyOrThrow(): UserDataPayload =
        body()?.takeIf { isSuccessful } ?: throw SyncHttpException(code())
}
