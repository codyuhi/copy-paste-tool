package online.codyuhi.copypastetool.data.api

import online.codyuhi.copypastetool.data.model.AuthResponse
import online.codyuhi.copypastetool.data.model.GenericResponse
import online.codyuhi.copypastetool.data.model.HistoryItems
import online.codyuhi.copypastetool.data.model.LoginRequest
import online.codyuhi.copypastetool.data.model.PutDataRequest
import online.codyuhi.copypastetool.data.model.RegisterRequest
import online.codyuhi.copypastetool.data.model.UsageTotals
import online.codyuhi.copypastetool.data.model.UsageUpload
import online.codyuhi.copypastetool.data.model.User
import online.codyuhi.copypastetool.data.model.UserDataPayload
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Url

interface CopyPasteApi {
    @POST("api/auth/register")
    suspend fun register(@Body req: RegisterRequest): Response<AuthResponse>

    @POST("api/auth/login")
    suspend fun login(@Body req: LoginRequest): Response<AuthResponse>

    @POST("api/auth/logout")
    suspend fun logout(@Header("Authorization") auth: String): Response<GenericResponse>

    @GET("api/auth/me")
    suspend fun getMe(@Header("Authorization") auth: String): Response<Map<String, User>>

    @GET("api/data")
    suspend fun getData(@Header("Authorization") auth: String): Response<UserDataPayload>

    @PUT("api/data")
    suspend fun putData(
        @Header("Authorization") auth: String,
        @Body req: PutDataRequest
    ): Response<UserDataPayload>

    @PUT("api/usage")
    suspend fun putUsage(@Header("Authorization") auth: String, @Body req: UsageUpload): Response<UsageTotals>

    @DELETE("api/usage")
    suspend fun clearUsage(@Header("Authorization") auth: String): Response<UsageTotals>

    // Admin-only; anyone else gets a 404.
    @GET("api/lihim/data")
    suspend fun getLihimData(@Header("Authorization") auth: String): Response<UserDataPayload>

    @PUT("api/lihim/data")
    suspend fun putLihimData(
        @Header("Authorization") auth: String,
        @Body req: UserDataPayload
    ): Response<GenericResponse>

    // Trash and versions have the same routes under api/ and api/lihim/.
    @GET
    suspend fun getHistory(@Header("Authorization") auth: String, @Url url: String): Response<HistoryItems>

    @POST
    suspend fun restoreHistory(@Header("Authorization") auth: String, @Url url: String): Response<GenericResponse>

    @DELETE
    suspend fun deleteHistory(@Header("Authorization") auth: String, @Url url: String): Response<GenericResponse>

    @GET("healthz")
    suspend fun getHealth(): Response<Map<String, String>>
}
