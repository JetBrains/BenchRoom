package org.jetbrains.research.benchmark.assistant.statistics

import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import org.jetbrains.research.benchmark.assistant.util.Const
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.io.path.writeText

abstract class StatsWriter<T : ProcessStatistics> {
    abstract val name: String
    abstract val serializer: KSerializer<T>
    val statisticsDir: Path =  Path.of(Const.projectRoot,"build", "cache", "statistics")

    private val fileNameFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")

    private val json = Json {
        encodeDefaults = true
        prettyPrint = true
    }

    fun defaultOutputPath(now: LocalDateTime = LocalDateTime.now()): Path =
        statisticsDir.resolve("$name-${now.format(fileNameFormatter)}.json")

    fun write(statistics: T, outputPath: Path = defaultOutputPath()): Path {
        Files.createDirectories(outputPath.parent)
        outputPath.writeText(json.encodeToString(serializer, statistics))
        return outputPath
    }
}

object ExecutionStatsWriter : StatsWriter<ExecutionValidationStatistics>(){
    override val name: String
        get() = "execution-statistics"
    override val serializer: KSerializer<ExecutionValidationStatistics>
        get() = ExecutionValidationStatistics.serializer()
}

object SearchStatsWriter: StatsWriter<SearchStatistics>(){
    override val name: String
        get() = "search-statistics"
    override val serializer: KSerializer<SearchStatistics>
        get() = SearchStatistics.serializer()
}