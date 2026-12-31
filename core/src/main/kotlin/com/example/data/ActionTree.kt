package com.example.data

/** Named child lists of container actions. */
enum class Slot(val label: String) {
    THEN("Jika ditemukan"),
    ELSE("Jika tidak ditemukan"),
    BODY("Isi perulangan")
}

/** Address of an action list: the root list ([parentId] == null) or a slot of a container action. */
data class ContainerRef(val parentId: String? = null, val slot: Slot? = null) {
    companion object {
        val ROOT = ContainerRef()
    }
}

fun Action.slots(): List<Slot> = when (this) {
    is ImageAction, is TrackObjectAction, is TextAction, is ColorAction, is SelectAccountAction, is CheckVariableAction -> listOf(Slot.THEN, Slot.ELSE)
    is LoopAction -> listOf(Slot.BODY)
    else -> emptyList()
}

fun Action.childList(slot: Slot): List<Action> = when (this) {
    is ImageAction -> if (slot == Slot.THEN) thenActions else if (slot == Slot.ELSE) elseActions else emptyList()
    is TrackObjectAction -> if (slot == Slot.THEN) thenActions else if (slot == Slot.ELSE) elseActions else emptyList()
    is TextAction -> if (slot == Slot.THEN) thenActions else if (slot == Slot.ELSE) elseActions else emptyList()
    is ColorAction -> if (slot == Slot.THEN) thenActions else if (slot == Slot.ELSE) elseActions else emptyList()
    is SelectAccountAction -> if (slot == Slot.THEN) thenActions else if (slot == Slot.ELSE) elseActions else emptyList()
    is CheckVariableAction -> if (slot == Slot.THEN) thenActions else if (slot == Slot.ELSE) elseActions else emptyList()
    is LoopAction -> if (slot == Slot.BODY) actions else emptyList()
    else -> emptyList()
}

fun Action.withChildList(slot: Slot, list: List<Action>): Action = when (this) {
    is ImageAction -> when (slot) {
        Slot.THEN -> copy(thenActions = list)
        Slot.ELSE -> copy(elseActions = list)
        else -> this
    }
    is TrackObjectAction -> when (slot) {
        Slot.THEN -> copy(thenActions = list)
        Slot.ELSE -> copy(elseActions = list)
        else -> this
    }
    is TextAction -> when (slot) {
        Slot.THEN -> copy(thenActions = list)
        Slot.ELSE -> copy(elseActions = list)
        else -> this
    }
    is ColorAction -> when (slot) {
        Slot.THEN -> copy(thenActions = list)
        Slot.ELSE -> copy(elseActions = list)
        else -> this
    }
    is SelectAccountAction -> when (slot) {
        Slot.THEN -> copy(thenActions = list)
        Slot.ELSE -> copy(elseActions = list)
        else -> this
    }
    is CheckVariableAction -> when (slot) {
        Slot.THEN -> copy(thenActions = list)
        Slot.ELSE -> copy(elseActions = list)
        else -> this
    }
    is LoopAction -> if (slot == Slot.BODY) copy(actions = list) else this
    else -> this
}

/** Applies [block] to every child list recursively, returning a rebuilt action. */
private fun Action.mapChildLists(block: (List<Action>) -> List<Action>): Action {
    var result = this
    for (slot in slots()) {
        result = result.withChildList(slot, block(result.childList(slot)))
    }
    return result
}

fun List<Action>.findAction(id: String): Action? {
    for (a in this) {
        if (a.id == id) return a
        for (slot in a.slots()) {
            a.childList(slot).findAction(id)?.let { return it }
        }
    }
    return null
}

fun List<Action>.updateAction(id: String, transform: (Action) -> Action): List<Action> = map { a ->
    if (a.id == id) transform(a) else a.mapChildLists { it.updateAction(id, transform) }
}

fun List<Action>.removeAction(id: String): List<Action> =
    filter { it.id != id }.map { a -> a.mapChildLists { it.removeAction(id) } }

fun List<Action>.moveAction(id: String, delta: Int): List<Action> {
    val idx = indexOfFirst { it.id == id }
    if (idx >= 0) {
        val target = (idx + delta).coerceIn(0, size - 1)
        if (target == idx) return this
        val list = toMutableList()
        val item = list.removeAt(idx)
        list.add(target, item)
        return list
    }
    return map { a -> a.mapChildLists { it.moveAction(id, delta) } }
}

/** Moves an action from [fromIndex] to [toIndex] inside the specified container (root or nested branch). */
fun List<Action>.reorderInContainer(ref: ContainerRef, fromIndex: Int, toIndex: Int): List<Action> {
    fun reorderList(list: List<Action>): List<Action> {
        if (fromIndex !in list.indices || toIndex !in list.indices || fromIndex == toIndex) return list
        val mutable = list.toMutableList()
        val item = mutable.removeAt(fromIndex)
        mutable.add(toIndex, item)
        return mutable
    }
    if (ref.parentId == null || ref.slot == null) return reorderList(this)
    return updateAction(ref.parentId) { parent ->
        parent.withChildList(ref.slot, reorderList(parent.childList(ref.slot)))
    }
}

fun List<Action>.duplicateAction(id: String): List<Action> {
    val idx = indexOfFirst { it.id == id }
    if (idx >= 0) {
        val list = toMutableList()
        list.add(idx + 1, listOf(this[idx]).cloneWithRemappedIds().first())
        return list
    }
    return map { a -> a.mapChildLists { it.duplicateAction(id) } }
}

/** Clones an action tree with fresh IDs while keeping internal [JumpAction.targetActionId] links intact. */
fun List<Action>.cloneWithRemappedIds(idGenerator: () -> String = { newId() }): List<Action> {
    if (isEmpty()) return this
    val idMap = HashMap<String, String>()
    for (a in walk()) {
        idMap[a.id] = idGenerator()
    }
    return map { it.withMappedIds(idMap) }
}

fun List<Action>.insertInto(ref: ContainerRef, action: Action): List<Action> {
    if (ref.parentId == null || ref.slot == null) return this + action
    return updateAction(ref.parentId) { parent ->
        parent.withChildList(ref.slot, parent.childList(ref.slot) + action)
    }
}

/** Depth-first walk over every action in the tree. */
fun List<Action>.walk(): Sequence<Action> = sequence {
    for (a in this@walk) {
        yield(a)
        for (slot in a.slots()) yieldAll(a.childList(slot).walk())
    }
}

/** Depth-first walk carrying the immediate enclosing branch [Slot] (null for top-level actions). */
fun List<Action>.walkWithSlot(enclosing: Slot? = null): Sequence<Pair<Action, Slot?>> = sequence {
    for (a in this@walkWithSlot) {
        yield(a to enclosing)
        for (slot in a.slots()) yieldAll(a.childList(slot).walkWithSlot(slot))
    }
}

/** Recursively transforms every action in the tree. */
fun List<Action>.mapAllActions(transform: (Action) -> Action): List<Action> = map { a ->
    val mappedChildren = a.mapChildLists { it.mapAllActions(transform) }
    transform(mappedChildren)
}

/** Returns the action list for [branchId] (empty string = Jalur Utama). */
fun Macro.actionsForBranch(branchId: String): List<Action> =
    if (branchId.isBlank()) actions else branches.firstOrNull { it.id == branchId }?.actions.orEmpty()

/** Returns a human-readable label for [branchId] ("Jalur Utama" when blank). */
fun Macro.branchDisplayName(branchId: String): String =
    if (branchId.isBlank()) "Jalur Utama"
    else branches.firstOrNull { it.id == branchId }?.name?.ifBlank { "Cabang" } ?: "Jalur Utama"

/** Returns a copy of this [Macro] with the actions of [branchId] (empty = Jalur Utama) transformed. */
fun Macro.updateBranchActions(branchId: String, transform: (List<Action>) -> List<Action>): Macro =
    if (branchId.isBlank()) {
        copy(actions = transform(actions))
    } else {
        copy(branches = branches.map { b -> if (b.id == branchId) b.copy(actions = transform(b.actions)) else b })
    }

/** Depth-first walk over main [Macro.actions], all named [Macro.branches], [Macro.stuckActions], [Macro.accountSwitch] switchActions, and [Macro.delayWatchers] rule actions. */
fun Macro.allActionsSequence(): Sequence<Action> = sequence {
    yieldAll(actions.walk())
    for (b in branches) {
        yieldAll(b.actions.walk())
    }
    yieldAll(stuckActions.walk())
    yieldAll(accountSwitch.switchActions.walk())
    for (cfg in delayWatchers.values) {
        for (rule in cfg.rules) {
            yieldAll(rule.onMatchActions.walk())
        }
    }
}

fun Macro.findAnyAction(id: String): Action? =
    actions.findAction(id)
        ?: branches.firstNotNullOfOrNull { it.actions.findAction(id) }
        ?: stuckActions.findAction(id)
        ?: accountSwitch.switchActions.findAction(id)
        ?: delayWatchers.values.asSequence()
            .flatMap { it.rules.asSequence() }
            .firstNotNullOfOrNull { it.onMatchActions.findAction(id) }

/**
 * Finds [id] along with its immediate enclosing [Slot] (Then / Else / Body / null) across
 * Jalur Utama, all named [Macro.branches], [Macro.stuckActions], [Macro.accountSwitch] switchActions,
 * and [Macro.delayWatchers] rule actions.
 */
fun Macro.findAnyActionWithSlot(id: String): Pair<Action, Slot?>? =
    actions.walkWithSlot().firstOrNull { it.first.id == id }
        ?: branches.firstNotNullOfOrNull { b -> b.actions.walkWithSlot().firstOrNull { it.first.id == id } }
        ?: stuckActions.walkWithSlot().firstOrNull { it.first.id == id }
        ?: accountSwitch.switchActions.walkWithSlot().firstOrNull { it.first.id == id }
        ?: delayWatchers.values.asSequence()
            .flatMap { it.rules.asSequence() }
            .firstNotNullOfOrNull { r -> r.onMatchActions.walkWithSlot().firstOrNull { it.first.id == id } }

/**
 * Inserts [action] into [ref] by automatically locating whichever container (Jalur Utama, named branch,
 * stuckActions, accountSwitch.switchActions, or delayWatchers) owns [ref.parentId]. When [ref.parentId] is null,
 * appends to [defaultBranchId] (empty = Jalur Utama).
 */
fun Macro.insertIntoAnyContainer(
    ref: ContainerRef,
    action: Action,
    defaultBranchId: String = ""
): Macro {
    val parentId = ref.parentId
    if (parentId.isNullOrBlank() || ref.slot == null) {
        return updateBranchActions(defaultBranchId) { it + action }
    }
    return when {
        actions.findAction(parentId) != null ->
            copy(actions = actions.insertInto(ref, action))
        branches.any { it.actions.findAction(parentId) != null } ->
            copy(
                branches = branches.map { b ->
                    if (b.actions.findAction(parentId) != null) {
                        b.copy(actions = b.actions.insertInto(ref, action))
                    } else b
                }
            )
        stuckActions.findAction(parentId) != null ->
            copy(stuckActions = stuckActions.insertInto(ref, action))
        accountSwitch.switchActions.findAction(parentId) != null ->
            copy(
                accountSwitch = accountSwitch.copy(
                    switchActions = accountSwitch.switchActions.insertInto(ref, action)
                )
            )
        delayWatchers.values.any { cfg -> cfg.rules.any { it.onMatchActions.findAction(parentId) != null } } ->
            copy(
                delayWatchers = delayWatchers.mapValues { (_, cfg) ->
                    cfg.copy(
                        rules = cfg.rules.map { r ->
                            if (r.onMatchActions.findAction(parentId) != null) {
                                r.copy(onMatchActions = r.onMatchActions.insertInto(ref, action))
                            } else r
                        }
                    )
                }
            )
        else -> updateBranchActions(defaultBranchId) { it.insertInto(ref, action) }
    }
}

fun Macro.isStuckAction(id: String): Boolean =
    stuckActions.findAction(id) != null

fun Macro.isSwitchAccountAction(id: String): Boolean =
    accountSwitch.switchActions.findAction(id) != null

/** Returns the top-level action list that owns [actionId] (main, a named branch, stuckActions, switchActions, or a delay watcher rule). */
fun Macro.ownerListForAction(actionId: String): List<Action> = when {
    actions.findAction(actionId) != null -> actions
    stuckActions.findAction(actionId) != null -> stuckActions
    accountSwitch.switchActions.findAction(actionId) != null -> accountSwitch.switchActions
    else -> branches.firstOrNull { it.actions.findAction(actionId) != null }?.actions
        ?: delayWatchers.values.asSequence()
            .flatMap { it.rules.asSequence() }
            .firstOrNull { it.onMatchActions.findAction(actionId) != null }
            ?.onMatchActions
        ?: actions
}

fun Macro.updateAnyAction(id: String, transform: (Action) -> Action): Macro = when {
    actions.findAction(id) != null -> copy(actions = actions.updateAction(id, transform))
    branches.any { it.actions.findAction(id) != null } -> copy(
        branches = branches.map { b ->
            if (b.actions.findAction(id) != null) b.copy(actions = b.actions.updateAction(id, transform)) else b
        }
    )
    stuckActions.findAction(id) != null -> copy(stuckActions = stuckActions.updateAction(id, transform))
    accountSwitch.switchActions.findAction(id) != null -> copy(
        accountSwitch = accountSwitch.copy(switchActions = accountSwitch.switchActions.updateAction(id, transform))
    )
    delayWatchers.values.any { cfg -> cfg.rules.any { it.onMatchActions.findAction(id) != null } } -> copy(
        delayWatchers = delayWatchers.mapValues { (_, cfg) ->
            cfg.copy(
                rules = cfg.rules.map { r ->
                    if (r.onMatchActions.findAction(id) != null) {
                        r.copy(onMatchActions = r.onMatchActions.updateAction(id, transform))
                    } else r
                }
            )
        }
    )
    else -> this
}

fun Macro.removeAnyAction(id: String): Macro = when {
    actions.findAction(id) != null -> copy(actions = actions.removeAction(id)).pruneOrphanDelayWatchers()
    branches.any { it.actions.findAction(id) != null } -> copy(
        branches = branches.map { b ->
            if (b.actions.findAction(id) != null) b.copy(actions = b.actions.removeAction(id)) else b
        }
    ).pruneOrphanDelayWatchers()
    stuckActions.findAction(id) != null -> copy(stuckActions = stuckActions.removeAction(id)).pruneOrphanDelayWatchers()
    accountSwitch.switchActions.findAction(id) != null -> copy(
        accountSwitch = accountSwitch.copy(switchActions = accountSwitch.switchActions.removeAction(id))
    ).pruneOrphanDelayWatchers()
    delayWatchers.values.any { cfg -> cfg.rules.any { it.onMatchActions.findAction(id) != null } } -> copy(
        delayWatchers = delayWatchers.mapValues { (_, cfg) ->
            cfg.copy(
                rules = cfg.rules.map { r ->
                    if (r.onMatchActions.findAction(id) != null) {
                        r.copy(onMatchActions = r.onMatchActions.removeAction(id))
                    } else r
                }
            )
        }
    )
    else -> this
}

fun Macro.moveAnyAction(id: String, delta: Int): Macro = when {
    actions.findAction(id) != null -> copy(actions = actions.moveAction(id, delta))
    branches.any { it.actions.findAction(id) != null } -> copy(
        branches = branches.map { b ->
            if (b.actions.findAction(id) != null) b.copy(actions = b.actions.moveAction(id, delta)) else b
        }
    )
    stuckActions.findAction(id) != null -> copy(stuckActions = stuckActions.moveAction(id, delta))
    accountSwitch.switchActions.findAction(id) != null -> copy(
        accountSwitch = accountSwitch.copy(switchActions = accountSwitch.switchActions.moveAction(id, delta))
    )
    delayWatchers.values.any { cfg -> cfg.rules.any { it.onMatchActions.findAction(id) != null } } -> copy(
        delayWatchers = delayWatchers.mapValues { (_, cfg) ->
            cfg.copy(
                rules = cfg.rules.map { r ->
                    if (r.onMatchActions.findAction(id) != null) {
                        r.copy(onMatchActions = r.onMatchActions.moveAction(id, delta))
                    } else r
                }
            )
        }
    )
    else -> this
}

/** Returns "" if [actionId] belongs to Jalur Utama, the [MacroBranch.id] if in a branch, or null if in stuckActions / switchActions / not found. */
fun Macro.branchIdOfAction(actionId: String): String? = when {
    actions.findAction(actionId) != null -> ""
    else -> branches.firstOrNull { it.actions.findAction(actionId) != null }?.id
}

/** Moves [actionId] out of its current branch (or Jalur Utama) into [targetBranchId] (empty string = Jalur Utama). */
fun Macro.moveActionToBranch(actionId: String, targetBranchId: String): Macro {
    val found = findAnyAction(actionId) ?: return this
    val cleanTarget = targetBranchId.trim()
    if (cleanTarget.isNotBlank() && branches.none { it.id == cleanTarget }) return this
    val currentBranch = branchIdOfAction(actionId)
    if (currentBranch != null && currentBranch == cleanTarget &&
        actionsForBranch(cleanTarget).any { it.id == actionId }
    ) {
        return this
    }
    val movedIds = listOf(found).walk().map { it.id }.toHashSet()
    val preservedWatchers = delayWatchers.filterKeys { it in movedIds }
    val removed = removeAnyAction(actionId)
    val moved = removed.updateBranchActions(cleanTarget) { it + found }
    return if (preservedWatchers.isEmpty()) moved else moved.copy(delayWatchers = moved.delayWatchers + preservedWatchers)
}

fun Macro.imageNames(): Set<String> = buildSet {
    bannedImages.filter { it.isNotBlank() }.forEach { add(it) }
    accountSwitch.accounts.forEach { acc ->
        if (acc.fallbackImageName.isNotBlank()) add(acc.fallbackImageName)
    }
    delayWatchers.values.forEach { cfg ->
        cfg.rules.forEach { r ->
            if (r.conditionType == DelayWatchConditionType.IMAGE && r.imageName.isNotBlank()) {
                add(r.imageName.trim())
            }
        }
    }
    for (a in allActionsSequence()) {
        when (a) {
            is ImageAction -> {
                a.allTargetImageNames().forEach { add(it) }
                a.bannedImages.filter { it.isNotBlank() }.forEach { add(it) }
            }
            is TrackObjectAction -> a.allTemplateNames().forEach { add(it) }
            is BranchRouterAction -> {
                a.rules.forEach { r ->
                    if (r.conditionType == BranchConditionType.IMAGE && r.imageName.isNotBlank()) {
                        add(r.imageName)
                    }
                }
            }
            else -> Unit
        }
    }
}

fun Macro.countActions(): Int = actions.walk().count() + branches.sumOf { it.actions.walk().count() }

fun Macro.countStuckActions(): Int = stuckActions.walk().count()

fun Macro.countSwitchActions(): Int = accountSwitch.switchActions.walk().count()

/** Returns all enabled remote-controllable actions in depth-first macro execution order. */
fun Macro.enabledRemoteActions(): List<Pair<Action, ActionRemoteControl>> {
    if (actionRemoteControls.isEmpty()) return emptyList()
    val result = ArrayList<Pair<Action, ActionRemoteControl>>()
    val seenIds = HashSet<String>()
    for (act in allActionsSequence()) {
        val ctrl = actionRemoteControls[act.id] ?: continue
        if (!ctrl.enabled) continue
        val slug = ctrl.normalizedId()
        if (slug.isEmpty()) continue
        if (seenIds.add(act.id)) {
            result += act to ctrl
        }
    }
    return result
}

/** Updates or removes the [ActionRemoteControl] entry for [actionId] while keeping valid entries intact. */
fun Macro.withActionRemoteControl(actionId: String, control: ActionRemoteControl?): Macro {
    val updated = actionRemoteControls.toMutableMap()
    if (control == null || !control.enabled) {
        updated.remove(actionId)
    } else {
        updated[actionId] = control.copy(remoteId = RemoteIdSanitizer.sanitize(control.remoteId))
    }
    return copy(actionRemoteControls = updated)
}

/** Removes any stale [actionRemoteControls] entries whose action IDs no longer exist in this macro. */
fun Macro.pruneOrphanRemoteControls(): Macro {
    if (actionRemoteControls.isEmpty()) return this
    val liveIds = allActionsSequence().map { it.id }.toHashSet()
    val cleaned = actionRemoteControls.filterKeys { it in liveIds }
    return if (cleaned.size == actionRemoteControls.size) this else copy(actionRemoteControls = cleaned)
}

/**
 * Updates or removes the [ActionCalibrationSpec] entry for [actionId].
 * Strictly ignores non-calibratable action kinds (only ImageAction, numeric TextAction, and READ_OCR_NUMBER).
 */
fun Macro.withActionCalibration(action: Action, spec: ActionCalibrationSpec?): Macro {
    val kind = ActionCalibrationSupport.kindFor(action)
    val updated = actionCalibrations.toMutableMap()
    if (kind == null || spec == null || !spec.enabled) {
        updated.remove(action.id)
    } else {
        val existingKey = actionCalibrations[action.id]?.stableKey?.takeIf { it.isNotBlank() }
        val stableKey = spec.stableKey.trim().ifBlank { existingKey ?: action.id }
        updated[action.id] = spec.copy(
            enabled = true,
            stableKey = stableKey,
            kind = kind,
            allowReplaceImage = if (kind == ActionCalibrationKind.IMAGE) spec.allowReplaceImage else false,
            allowEditNumber = if (ActionCalibrationSupport.supportsNumberEdit(action)) spec.allowEditNumber else false
        )
    }
    return copy(actionCalibrations = updated)
}

/** Removes any stale or unsupported [actionCalibrations] entries whose action IDs no longer exist or changed mode. */
fun Macro.pruneOrphanActionCalibrations(): Macro {
    if (actionCalibrations.isEmpty()) return this
    val validById = allActionsSequence()
        .filter { ActionCalibrationSupport.supportsCalibration(it) }
        .associateBy { it.id }
    val cleaned = actionCalibrations.filterKeys { it in validById }
    return if (cleaned.size == actionCalibrations.size) this else copy(actionCalibrations = cleaned)
}

/** Updates or removes the [DelayWatchConfig] entry for [actionId]. */
fun Macro.withDelayWatcher(actionId: String, config: DelayWatchConfig?): Macro {
    val updated = delayWatchers.toMutableMap()
    if (config == null || (!config.enabled && config.rules.isEmpty())) {
        updated.remove(actionId)
    } else {
        updated[actionId] = config.copy(
            checkIntervalMs = config.checkIntervalMs.coerceIn(150L, 5000L)
        )
    }
    return copy(delayWatchers = updated)
}

/** Updates a single [DelayWatchRule] belonging to [actionId] inside [Macro.delayWatchers]. */
fun Macro.updateDelayWatchRule(
    actionId: String,
    ruleId: String,
    transform: (DelayWatchRule) -> DelayWatchRule
): Macro {
    val cfg = delayWatchers[actionId] ?: return this
    var changed = false
    val nextRules = cfg.rules.map { r ->
        if (r.id == ruleId) {
            changed = true
            transform(r)
        } else r
    }
    if (!changed) return this
    return withDelayWatcher(actionId, cfg.copy(rules = nextRules))
}

/** Removes any stale [delayWatchers] entries whose owner action IDs no longer exist in this macro. */
fun Macro.pruneOrphanDelayWatchers(): Macro {
    if (delayWatchers.isEmpty()) return this
    val ownerIds = buildSet {
        actions.walk().forEach { add(it.id) }
        branches.forEach { b -> b.actions.walk().forEach { add(it.id) } }
        stuckActions.walk().forEach { add(it.id) }
        accountSwitch.switchActions.walk().forEach { add(it.id) }
    }
    val cleaned = delayWatchers.filterKeys { it in ownerIds }
    return if (cleaned.size == delayWatchers.size) this else copy(delayWatchers = cleaned)
}



