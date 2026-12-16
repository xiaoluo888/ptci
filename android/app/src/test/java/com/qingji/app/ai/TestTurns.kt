package com.qingji.app.ai

import org.json.JSONArray

internal fun plan(query: Query, id: String = "lookup") =
    ModelTurn(calls = listOf(ToolCall(id, LedgerTool.NAME, LedgerTool.encode(query).toString())))

internal fun JSONArray.lastContent() = getJSONObject(length() - 1).getString("content")
