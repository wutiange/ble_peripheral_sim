package com.bleperipheral.sim.webui

import org.json.JSONObject

fun successResponse(requestId: String): JSONObject = JSONObject()
    .put("type", "response")
    .put("requestId", requestId)
    .put("ok", true)

fun errorResponse(requestId: String, message: String): JSONObject = successResponse(requestId)
    .put("ok", false)
    .put("error", message)
