package org.jetbrains.research.benchmark.assistant.config

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import kotlin.io.path.absolutePathString
import kotlin.io.path.readText

suspend inline fun <reified T> loadConfig(
    envVarName: String,
    configPath: Path?,
    json: Json = Json,
    defaultConfigPath: Path? = configPath?.let { getDefaultConfigPath(it) },
    envProvider: EnvProvider = SystemEnvProvider
): T {
    return loadFromEnv<T>(envVarName, json, envProvider)
        ?: loadFromFile(configPath, json)
        ?: loadFromFile(defaultConfigPath, json)
        ?: throw IllegalArgumentException(
            "Config not found. Please set config as env variable $envVarName, in file ${configPath?.absolutePathString()}, or in default config ${defaultConfigPath?.absolutePathString()}"
        )
}

fun getDefaultConfigPath(configPath: Path, defaultConfigDir: String = "default"): Path? {
    val parent = configPath.parent ?: return null
    val configDirIndex = generateSequence(parent) { it.parent }
        .indexOfFirst { it.fileName?.toString() == "config" }

    if (configDirIndex == -1) return null

    val configDir = generateSequence(parent) { it.parent }.elementAt(configDirIndex)
    return configDir.resolve(defaultConfigDir).resolve(configPath.fileName)
}

// We cannot change the actual env variables during execution. Thus, we need this for testing.
interface EnvProvider {
    fun getEnv(name: String): String?
}

object SystemEnvProvider : EnvProvider {
    override fun getEnv(name: String): String? = System.getenv(name)
}

inline fun <reified T> loadFromEnv(envVarName: String, json: Json, envProvider: EnvProvider = SystemEnvProvider): T? {
    val content = envProvider.getEnv(envVarName) ?: return null
    return try {
        json.decodeFromString<T>(content)
    } catch (e: SerializationException) {
        throw IllegalArgumentException(
            "Error parsing JSON from environment variable $envVarName. Make sure it has the correct format.", e
        )
    }
}

suspend inline fun <reified T> loadFromFile(configPath: Path?, json: Json): T? = withContext(Dispatchers.IO) {
    if (configPath == null) return@withContext null

    try {
        json.decodeFromString<T>(configPath.readText())
    } catch (e: SerializationException) {
        throw IllegalArgumentException(
            "Error parsing JSON file: ${configPath.absolutePathString()}. Make sure it has the correct format.", e
        )
    } catch (_: NoSuchFileException) {
        null
    }
}
