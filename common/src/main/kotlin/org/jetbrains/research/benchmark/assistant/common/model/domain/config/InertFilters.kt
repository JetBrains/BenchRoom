package org.jetbrains.research.benchmark.assistant.common.model.domain.config

/**
 * Filters switched on but configured so they cannot do their job — accepting every candidate (an
 * empty "has one of" list is a pass-through) or rejecting every one (no file suffix means no file
 * is read). Either way the search reads as configured and is not.
 *
 * Mirrored by `filterConfigError` in `frontend/src/lib/config.ts`; the two must stay in step.
 *
 * Only [MainConfig.codeChangeType]'s own section is checked alongside [repoSearch]: the other is
 * never consulted by the search, and the editor hides it, so rejecting on it would block a save
 * with nothing on screen to fix.
 */
fun inertFilters(
    main: MainConfig,
    repoSearch: RepoSearchConfig.Search,
    commitSearch: CommitSearchConfig.Search,
    prSearch: PRSearchConfig.Search,
): List<String> = buildList {
    with(repoSearch) {
        if (languageFilter.enabled && languageFilter.language.isBlank()) {
            add("language_filter.language is blank")
        }
        // A zero floor with no ceiling is `stars:>=0`; either bound on its own is a real window.
        if (starCountFilter.enabled && starCountFilter.minStars <= 0 && starCountFilter.maxStars == null) {
            add("star_count_filter has neither a min_stars floor nor a max_stars ceiling")
        }
        if (containsFileFilter.enabled &&
            containsFileFilter.containsAllFiles.none { it.isNotBlank() } &&
            containsFileFilter.containsAtLeastOneFiles.none { it.isNotBlank() }
        ) {
            add("contains_file_filter names no file")
        }
        if (hasDependencyFilter.enabled &&
            hasDependencyFilter.hasAllDependencies.none { it.isNotBlank() } &&
            hasDependencyFilter.hasAtLeastOneDependencies.none { it.isNotBlank() }
        ) {
            add("has_dependency_filter names no dependency")
        }
        if (hasParentDependencyFilter.enabled &&
            hasParentDependencyFilter.hasAtLeastOneParentDependencies.none { it.isNotBlank() }
        ) {
            add("has_parent_dependency_filter names no parent dependency")
        }
        if (testFileCountFilter.enabled && testFileCountFilter.minTestFiles < 1) {
            add("test_file_count_filter.min_test_files must be at least 1")
        }
        if (topicFilter.enabled && topicFilter.topic.isBlank()) {
            add("topic_filter.topic is blank")
        }
        if (fileContentMatchesFilter.enabled) {
            if (fileContentMatchesFilter.filePathSuffixes.none { it.isNotBlank() }) {
                add("file_content_matches_filter.file_path_suffixes is empty, so no file is read")
            }
            // Groups are ANDed and patterns within one ORed, so one empty group can never match
            // and rejects every repository on its own.
            val groups = fileContentMatchesFilter.requiredGroups
            if (groups.none { group -> group.any { it.isNotBlank() } }) {
                add("file_content_matches_filter.required_groups is empty")
            } else if (groups.any { group -> group.none { it.isNotBlank() } }) {
                add("file_content_matches_filter.required_groups has an empty group, which nothing can match")
            }
            if (fileContentMatchesFilter.maxFilesToRead < 1) {
                add("file_content_matches_filter.max_files_to_read must be at least 1")
            }
        }
    }

    when (main.codeChangeType) {
        CodeChangeType.PR -> with(prSearch) {
            if (complexityFilter.enabled && complexityFilter.maxFiles < 1) {
                add("pr_search.complexity_filter.max_files must be at least 1")
            }
            if (hasCodeFileFilter.enabled && hasCodeFileFilter.fileExtensions.none { it.isNotBlank() }) {
                add("pr_search.has_code_file_filter names no extension, so no file matches")
            }
            if (hasTestFileFilter.enabled && hasTestFileFilter.fileExtensions.none { it.isNotBlank() }) {
                add("pr_search.has_test_file_filter names no extension, so no file matches")
            }
            addAll(aiDiffFilter.inertReasons("pr_search"))
        }

        CodeChangeType.COMMIT -> with(commitSearch) {
            if (complexityFilter.enabled && complexityFilter.maxFiles < 1) {
                add("commit_search.complexity_filter.max_files must be at least 1")
            }
            if (hasCodeFileFilter.enabled && hasCodeFileFilter.fileExtensions.none { it.isNotBlank() }) {
                add("commit_search.has_code_file_filter names no extension, so no file matches")
            }
            if (hasTestFileFilter.enabled && hasTestFileFilter.fileExtensions.none { it.isNotBlank() }) {
                add("commit_search.has_test_file_filter names no extension, so no file matches")
            }
            addAll(aiDiffFilter.inertReasons("commit_search"))
        }
    }
}

// The model name is only checked against the catalog where the filter is built: this module does not see the catalog.
private fun AIDiffFilterConfig.inertReasons(section: String): List<String> = buildList {
    if (!enabled) return@buildList
    if (prompt.isBlank()) add("$section.ai_diff_filter.prompt is blank")
    if (model.isBlank()) add("$section.ai_diff_filter.model is blank")
}
