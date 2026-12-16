package com.runformcoach.runformcoachai.data

import com.google.gson.JsonObject
import com.google.gson.annotations.SerializedName

data class AccountRecordVersion(
    @SerializedName("record_id") val recordId: String,
    @SerializedName("revision") val revision: Int,
    @SerializedName("created_at") val createdAt: Long,
    @SerializedName("fields") val fields: JsonObject?,
)

data class AccountRecordChange(
    @SerializedName("expected_revision") val expectedRevision: Int,
    @SerializedName("created_at") val createdAt: Long,
    @SerializedName("fields") val fields: JsonObject?,
    @SerializedName("delete") val delete: Boolean,
)

data class AccountRecordPage(
    @SerializedName("records") val records: List<AccountRecordVersion>,
    @SerializedName("next_after") val nextAfter: String?,
)
