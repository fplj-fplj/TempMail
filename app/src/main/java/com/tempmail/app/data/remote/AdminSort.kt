package com.tempmail.app.data.remote

/**
 * Sorting options accepted by `GET /admin/address`.
 *
 * The backend whitelists exactly these six column names and falls back to
 * `a.id` for anything else, so arbitrary input is neither needed nor useful.
 */
enum class AdminAddressSort(val apiValue: String, val label: String) {
    ID("id", "ID"),
    NAME("name", "邮箱地址"),
    CREATED_AT("created_at", "创建时间"),
    UPDATED_AT("updated_at", "更新时间"),
    MAIL_COUNT("mail_count", "收件数"),
    SEND_COUNT("send_count", "发件数"),
}

/**
 * Sort direction for `GET /admin/address`.
 *
 * The backend only treats the exact string `ascend` as ascending; **every other
 * value, including `asc`/`ascending`, means descending**. That quirk is encoded
 * here so callers cannot get it wrong.
 */
enum class SortDirection(val apiValue: String) {
    DESC("descend"),
    ASC("ascend");

    fun toggled(): SortDirection = if (this == ASC) DESC else ASC
}
