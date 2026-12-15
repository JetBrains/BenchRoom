package org.jetbrains.research.benchmark.assistant.vcs.repository.metadata

import org.jetbrains.research.benchmark.assistant.vcs.repository.RepoService
import org.w3c.dom.Node
import org.w3c.dom.NodeList
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory

internal class MavenProjectMetadataProvider(
    repoService: RepoService,
    override val maxDepthLimit: Int = 1
): ProjectMetadataProvider(repoService) {

    override fun hasDependency(dependency: String): Boolean {
        val pomContents = detectedBuildSystemFiles.filterKeys { it.endsWith("pom.xml") }.values
        return pomContents.any {
            checkDependencyInTag(
                dependency = dependency,
                dependencyTag = "dependency",
                pomXmlContent = it
            )
        }
    }

    override fun hasParentDependency(dependency: String): Boolean {
        val pomContent = detectedBuildSystemFiles["pom.xml"]?: return false

        return checkDependencyInTag(
            dependency = dependency,
            dependencyTag = "parent",
            pomXmlContent = pomContent
        )
    }

    private fun checkDependencyInTag(
        dependency: String,
        dependencyTag: String,
        pomXmlContent: String
    ): Boolean {

        val builder = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        val parsedPOM = try {
            builder.parse(InputSource(StringReader(pomXmlContent)))
        } catch (_: SAXException) {
            return false
        }
        val dependencyNodes = parsedPOM.getElementsByTagName(dependencyTag).asList()
        val detectedNodes = dependencyNodes.mapNotNull { dependencyNode ->
            val children = dependencyNode.childNodes.asList()
            val groupId = children.firstOrNull { it.nodeName == "groupId" }?.textContent?.trim()
            val artifactId = children.firstOrNull { it.nodeName == "artifactId" }?.textContent?.trim()
            val version = children.firstOrNull { it.nodeName == "version" }?.textContent?.trim()
            if (!groupId.isNullOrEmpty() && !artifactId.isNullOrEmpty()) {
                "$groupId:$artifactId" + (version?.let { ":$version" } ?: "")
            } else null
        }
        // Match each parsed groupId:artifactId[:version] coordinate against the pattern as a regex,
        // so callers can use the same regex patterns that other (content-based) providers accept.
        val pattern = Regex(dependency)
        return detectedNodes.any { pattern.containsMatchIn(it) }
    }

    override val buildSystemCandidateFiles: List<String> = MAVEN_MANIFESTS

    override fun getVersion(): String? {
        detectedBuildSystemFiles["pom.xml"]?.let {
            return extractMavenVersion(it)
        }
        return null
    }

    /**
     * Extracts the Maven version from the provided `pom.xml` content.
     *
     * The method reads and parses the XML content of a Maven `pom.xml` file, searching for
     * the `<version>` tag under the `<project>` section. If the version is enclosed in
     * property placeholders (e.g., `${property}`), it attempts to resolve the property value.
     *
     * @param pomXml The XML content of the Maven `pom.xml` file as a string.
     *               If null or invalid, the method returns null.
     * @return The extracted Maven version as a string, or null if the version could not
     *         be determined or an error occurs.
     */
    private fun extractMavenVersion(pomXml: String?): String? {
        return try {
            val builder = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            val doc = builder.parse(InputSource(StringReader(pomXml!!)))

            val versionNode = doc.getElementsByTagName("version")
                .let { nodes ->
                    (0 until nodes.length)
                        .map { nodes.item(it) }
                        .firstOrNull { it.parentNode.nodeName == "project" }
                }

            val rawVersion = versionNode?.textContent?.trim() ?: return null

            if (rawVersion.startsWith("\${") && rawVersion.endsWith("}")) {
                val key = rawVersion.removePrefix("\${").removeSuffix("}")
                val props = doc.getElementsByTagName(key)
                props.item(0)?.textContent?.trim()
            } else {
                rawVersion
            }
        } catch (_: Exception) {
            null
        }
    }
}

internal fun NodeList.asList(): List<Node> =
    (0 until length).map { item(it) }