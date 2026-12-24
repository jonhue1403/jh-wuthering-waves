package com.jh.wuwa

import android.app.Activity
import android.content.Context
import android.content.Intent

/** Edits one stored flow, identified by [EXTRA_FLOW_ID]. */
class FlowEditActivity : Activity() {
    companion object {
        const val EXTRA_FLOW_ID = "flow_id"
        fun intent(context: Context, flowId: String): Intent =
            Intent(context, FlowEditActivity::class.java).putExtra(EXTRA_FLOW_ID, flowId)
    }
}
