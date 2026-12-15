package org.jetbrains.research.benchmark.assistant.search.stage

import kotlinx.serialization.KSerializer
import org.jetbrains.research.benchmark.assistant.execution.storage.ValidationStorage
import org.jetbrains.research.benchmark.assistant.search.stage.storage.SearchStorage
import org.jetbrains.research.benchmark.assistant.tasks.builder.SWETaskBuilder

/** Where a search stage puts what it produces, and how many of those still wait for the stage after it. */
interface StageOutput<T> {
    suspend fun save(items: List<T>)
    suspend fun countPending(): Int
}

/** The output of a stage another search stage reads: a slot of the search's storage. */
class SlotOutput<T>(
    private val storage: SearchStorage,
    private val slot: StageDataSlot,
    private val serializer: KSerializer<T>,
) : StageOutput<T> {
    override suspend fun save(items: List<T>) = storage.saveNewItems(slot, items.map { SearchItem(it) }, serializer)
    override suspend fun countPending(): Int = storage.countPendingItems(slot, serializer)
}

/** The output of the stages that make tasks: the tasks wait for validation in its storage. */
class FoundTasksOutput(private val storage: ValidationStorage) : StageOutput<SWETaskBuilder> {
    override suspend fun save(items: List<SWETaskBuilder>) = storage.addFoundTasks(items)
    override suspend fun countPending(): Int = storage.countTasksWaitingForValidation()
}
