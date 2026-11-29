package com.example.automation

import com.example.data.Action
import com.example.data.BranchRouterAction
import com.example.data.CheckVariableAction
import com.example.data.ColorAction
import com.example.data.GoToBranchAction
import com.example.data.ImageAction
import com.example.data.LoopAction
import com.example.data.RunMacroAction
import com.example.data.SelectAccountAction
import com.example.data.SwitchAccountAction
import com.example.data.TextAction
import com.example.data.TrackObjectAction

/**
 * Structured outcome returned by [MacroRunner.testSingleAction] so the Floating Overlay
 * can render an instant pass/fail diagnostic card right on top of the active game.
 */
data class ActionTestResult(
    val actionId: String,
    val actionKindLabel: String,
    val dryRun: Boolean,
    val success: Boolean,
    val headline: String,
    val details: String = "",
    val elapsedMs: Long = 0L,
    val cancelled: Boolean = false
)

object ActionTestCapabilities {
    /**
     * Returns true for actions that benefit from a 2-button test bar:
     * "Cek Saja (Dry-Run)" vs "Uji Penuh (Live)".
     */
    fun supportsDryRunToggle(action: Action): Boolean = when (action) {
        is ImageAction,
        is TrackObjectAction,
        is TextAction,
        is ColorAction,
        is BranchRouterAction,
        is CheckVariableAction,
        is SelectAccountAction,
        is SwitchAccountAction,
        is LoopAction,
        is RunMacroAction,
        is GoToBranchAction -> true
        else -> false
    }
}
