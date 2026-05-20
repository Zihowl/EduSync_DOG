package dev.zihowl.dog.data.remote

import okhttp3.OkHttpClient
import org.json.JSONObject

/**
 * Sube, descarga y borra los archivos adjuntos cifrados de las notas del
 * usuario autenticado. El servidor solo recibe y devuelve texto cifrado
 * (`ciphertext`); nunca el binario en claro.
 */
class UserFileClient(
    private val client: OkHttpClient = GraphQL.defaultClient
) {

    /** Un archivo adjunto cifrado tal y como lo guarda el servidor. */
    data class RemoteFile(
        val fileUuid: String,
        val ciphertext: String?,
        val fileName: String,
        val fileSize: Long,
        val deletedAt: String?
    ) {
        val isDeleted: Boolean get() = deletedAt != null && deletedAt.isNotBlank()
    }

    sealed class Result {
        data object Success : Result()
        data class Error(val cause: Throwable?) : Result()
    }

    /** Sube (crea o reemplaza) un archivo adjunto cifrado. */
    suspend fun uploadFile(
        baseUrl: String,
        accessToken: String,
        fileUuid: String,
        ciphertext: String,
        fileName: String,
        fileSize: Long
    ): Result {
        val query = """
            mutation(${'$'}input: UploadFileInput!) {
              uploadUserFile(input: ${'$'}input) { fileUuid }
            }
        """.trimIndent()
        val input = JSONObject()
            .put("fileUuid", fileUuid)
            .put("ciphertext", ciphertext)
            .put("fileName", fileName)
            .put("fileSize", fileSize)
        val variables = JSONObject().put("input", input)
        return request(baseUrl, accessToken, query, variables)
    }

    /** Marca un archivo adjunto como borrado (tombstone) en el servidor. */
    suspend fun deleteFile(
        baseUrl: String,
        accessToken: String,
        fileUuid: String
    ): Result {
        val query = """
            mutation(${'$'}fileUuid: String!) {
              deleteUserFile(fileUuid: ${'$'}fileUuid)
            }
        """.trimIndent()
        val variables = JSONObject().put("fileUuid", fileUuid)
        return request(baseUrl, accessToken, query, variables)
    }

    /** Lista todos los archivos del usuario (incluye tombstones, sin ciphertext). */
    suspend fun listFiles(baseUrl: String, accessToken: String): List<RemoteFile> {
        val query = """
            query {
              myFiles { fileUuid fileName fileSize deletedAt }
            }
        """.trimIndent()
        val resp = GraphQL.post(client, baseUrl, query, JSONObject(), bearerToken = accessToken)
        if (resp.firstErrorMessage() != null) return emptyList()
        val arr = resp.data?.optJSONArray("myFiles") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let { o ->
                RemoteFile(
                    fileUuid = o.optString("fileUuid"),
                    ciphertext = null,
                    fileName = o.optString("fileName"),
                    fileSize = o.optLong("fileSize"),
                    deletedAt = o.optString("deletedAt").takeIf { !o.isNull("deletedAt") }
                )
            }
        }
    }

    /** Descarga un archivo adjunto cifrado concreto (con `ciphertext`). */
    suspend fun downloadFile(
        baseUrl: String,
        accessToken: String,
        fileUuid: String
    ): RemoteFile? {
        val query = """
            query(${'$'}fileUuid: String!) {
              myFile(fileUuid: ${'$'}fileUuid) { fileUuid ciphertext fileName fileSize deletedAt }
            }
        """.trimIndent()
        val variables = JSONObject().put("fileUuid", fileUuid)
        val resp = GraphQL.post(client, baseUrl, query, variables, bearerToken = accessToken)
        if (resp.firstErrorMessage() != null) return null
        val o = resp.data?.optJSONObject("myFile") ?: return null
        return RemoteFile(
            fileUuid = o.optString("fileUuid"),
            ciphertext = o.optString("ciphertext").takeIf { !o.isNull("ciphertext") },
            fileName = o.optString("fileName"),
            fileSize = o.optLong("fileSize"),
            deletedAt = o.optString("deletedAt").takeIf { !o.isNull("deletedAt") }
        )
    }

    private suspend fun request(
        baseUrl: String,
        accessToken: String,
        query: String,
        variables: JSONObject
    ): Result = runCatching {
        GraphQL.post(client, baseUrl, query, variables, bearerToken = accessToken)
    }.fold(
        onSuccess = { resp ->
            val msg = resp.firstErrorMessage()
            if (msg != null) Result.Error(IllegalStateException(msg)) else Result.Success
        },
        onFailure = { Result.Error(it) }
    )
}
