package org.jetbrains.research.benchmark.assistant.orchestrator.service
import kotlinx.coroutines.runBlocking
import org.jetbrains.research.benchmark.assistant.orchestrator.SHARED_OWNER_EMAIL
import org.jetbrains.research.benchmark.assistant.orchestrator.testCaller
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.CallerIdentity
import org.jetbrains.research.benchmark.assistant.orchestrator.auth.OwnerScope
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.UserRepository

import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.research.benchmark.assistant.orchestrator.SingleConnectionDataSource
import org.jetbrains.research.benchmark.assistant.common.model.domain.Collection
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.CollectionRepository
import org.jetbrains.research.benchmark.assistant.orchestrator.persistence.repository.ConfigRepository
import org.jetbrains.research.benchmark.assistant.orchestrator.resetDatabase
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class CollectionServiceTest {

    private lateinit var userRepo: UserRepository
    private lateinit var policy: VisibilityPolicy
    private lateinit var tester: CallerIdentity.User

    private lateinit var configRepo: ConfigRepository
    private lateinit var collectionRepo: CollectionRepository
    private lateinit var service: OrchestratorService

    companion object {
        private const val PRESET_NAME = "my-preset"
        private const val COLLECTION_TAG = "my-tag"

        @JvmStatic
        @BeforeAll
        fun setUpDatabase() {
            Database.connect(SingleConnectionDataSource())
        }
    }

    @BeforeEach
    fun setUp() {
        resetDatabase()
        userRepo = UserRepository(kotlinx.coroutines.Dispatchers.IO)
        policy = SharedPoolVisibilityPolicy(userRepo, SHARED_OWNER_EMAIL)
        tester = runBlocking { testCaller(userRepo) }
        configRepo = ConfigRepository(Dispatchers.IO)
        collectionRepo = CollectionRepository(Dispatchers.IO)
        service = orchestratorService()
    }

    @Test
    fun `create collection succeeds`() = runTest {
        val result = service.createCollection(tester, COLLECTION_TAG)

        assertIs<ServiceResult.Success<Collection>>(result)
        assertEquals(COLLECTION_TAG, result.value.tag)

        val collections = collectionRepo.findByTag(COLLECTION_TAG, OwnerScope.All)
        assertEquals(1, collections.size)
        assertEquals(result.value.id, collections.single().id)
    }

    // A caller who already owns the name must pick that collection by id: a second one with the same
    // name would make the name ambiguous for them.
    @Test
    fun `create collection rejects a tag the caller already owns as a conflict`() = runTest {
        val first = assertIs<ServiceResult.Success<Collection>>(service.createCollection(tester, COLLECTION_TAG))

        val result = service.createCollection(tester, COLLECTION_TAG)

        assertEquals(ErrorKind.Conflict, assertIs<ServiceResult.Error>(result).kind)
        assertEquals(listOf(first.value.id), collectionRepo.listAll(OwnerScope.All).map { it.id })
    }

    @Test
    fun `create collection allows a tag that only another owner holds`() = runTest {
        val other = testCaller(userRepo, email = "other@example.com")
        val othersCollection = assertIs<ServiceResult.Success<Collection>>(service.createCollection(other, COLLECTION_TAG))

        val result = assertIs<ServiceResult.Success<Collection>>(service.createCollection(tester, COLLECTION_TAG))

        assertEquals(tester.email, result.value.ownerEmail)
        assertEquals(2, collectionRepo.findByTag(COLLECTION_TAG, OwnerScope.All).size)
        assertEquals(other.email, othersCollection.value.ownerEmail)
    }

    // A nameless collection can be neither added to nor validated afterwards, so there is no point
    // in one existing. Blank is the same thing spelled differently.
    @Test
    fun `create collection rejects a blank tag`() = runTest {
        for (blank in listOf("", " ", "\t")) {
            val result = service.createCollection(tester, blank)

            assertContains(assertIs<ServiceResult.Error>(result).message, "collectionTag must not be blank")
        }
        assertEquals(emptyList(), collectionRepo.listAll(OwnerScope.All))
    }

    // Timestamps are given explicitly: two inserts land in the same millisecond, which is all the
    // stored precision there is, so their order would be arbitrary.
    @Test
    fun `list collections returns newest first`() = runTest {
        val day = Instant.parse("2026-08-01T00:00:00Z")
        assertNotNull(collectionRepo.createIfTagFree(Collection(id = "id-older", tag = "older", ownerEmail = tester.email, createdAt = day, updatedAt = day), ownerId = tester.id))
        val laterDay = Instant.parse("2026-08-02T00:00:00Z")
        assertNotNull(collectionRepo.createIfTagFree(Collection(id = "id-newer", tag = "newer", ownerEmail = tester.email, createdAt = laterDay, updatedAt = laterDay), ownerId = tester.id))

        val result = assertIs<ServiceResult.Success<List<Collection>>>(service.listCollections(policy.scopeFor(tester)))

        assertEquals(listOf("newer", "older"), result.value.map { it.tag })
    }

    @Test
    fun `get collection by id returns it`() = runTest {
        val created = collectionRepo.createIfTagFree(COLLECTION_TAG, ownerId = tester.id, ownerEmail = tester.email)
        assertNotNull(created)

        val found = assertIs<ServiceResult.Success<Collection>>(service.getCollectionById(created.id, policy.scopeFor(tester))).value

        // Not the whole object: the stored timestamps are truncated to milliseconds.
        assertEquals(created.id, found.id)
        assertEquals(COLLECTION_TAG, found.tag)
        assertEquals(tester.email, found.ownerEmail)
    }

    @Test
    fun `get collection by id reports an unknown id as not found`() = runTest {
        val result = service.getCollectionById("no-such-collection", policy.scopeFor(tester))

        assertEquals(ErrorKind.NotFound, assertIs<ServiceResult.Error>(result).kind)
    }

    // Outside the caller's scope a collection is indistinguishable from one that does not exist.
    @Test
    fun `get collection by id does not find another user's collection`() = runTest {
        val other = testCaller(userRepo, email = "other@example.com")
        val othersCollection = collectionRepo.createIfTagFree(COLLECTION_TAG, ownerId = other.id, ownerEmail = other.email)
        assertNotNull(othersCollection)

        val result = service.getCollectionById(othersCollection.id, policy.scopeFor(tester))

        assertEquals(ErrorKind.NotFound, assertIs<ServiceResult.Error>(result).kind)
    }

    @Test
    fun `update collection tag renames the collection`() = runTest {
        val created = assertNotNull(collectionRepo.createIfTagFree(COLLECTION_TAG, ownerId = tester.id, ownerEmail = tester.email))

        val result = service.updateCollectionTag(created.id, "renamed", policy.scopeFor(tester))

        assertIs<ServiceResult.Success<*>>(result)
        assertEquals("renamed", assertNotNull(collectionRepo.findById(created.id, OwnerScope.All)).tag)
        assertEquals(emptyList(), collectionRepo.findByTag(COLLECTION_TAG, OwnerScope.All))
    }

    @Test
    fun `update collection tag reports an unknown id as not found`() = runTest {
        val result = service.updateCollectionTag("no-such-collection", "renamed", policy.scopeFor(tester))

        assertEquals(ErrorKind.NotFound, assertIs<ServiceResult.Error>(result).kind)
    }

    @Test
    fun `update collection tag does not rename another user's collection`() = runTest {
        val other = testCaller(userRepo, email = "other@example.com")
        val othersCollection = assertNotNull(collectionRepo.createIfTagFree(COLLECTION_TAG, ownerId = other.id, ownerEmail = other.email))

        val result = service.updateCollectionTag(othersCollection.id, "renamed", policy.scopeFor(tester))

        assertEquals(ErrorKind.NotFound, assertIs<ServiceResult.Error>(result).kind)
        assertEquals(COLLECTION_TAG, assertNotNull(collectionRepo.findById(othersCollection.id, OwnerScope.All)).tag)
    }

    @Test
    fun `update collection tag allows a tag that only another owner holds`() = runTest {
        val other = testCaller(userRepo, email = "other@example.com")
        assertNotNull(collectionRepo.createIfTagFree("taken-by-other", ownerId = other.id, ownerEmail = other.email))
        val created = assertNotNull(collectionRepo.createIfTagFree(COLLECTION_TAG, ownerId = tester.id, ownerEmail = tester.email))

        val result = service.updateCollectionTag(created.id, "taken-by-other", policy.scopeFor(tester))

        assertIs<ServiceResult.Success<*>>(result)
        assertEquals("taken-by-other", assertNotNull(collectionRepo.findById(created.id, OwnerScope.All)).tag)
    }

    // Same rule as creation: a caller's tags must stay unique among their own collections.
    @Test
    fun `update collection tag rejects a tag the owner already holds as a conflict`() = runTest {
        assertNotNull(collectionRepo.createIfTagFree("taken", ownerId = tester.id, ownerEmail = tester.email))
        val created = assertNotNull(collectionRepo.createIfTagFree(COLLECTION_TAG, ownerId = tester.id, ownerEmail = tester.email))

        val result = service.updateCollectionTag(created.id, "taken", policy.scopeFor(tester))

        assertEquals(ErrorKind.Conflict, assertIs<ServiceResult.Error>(result).kind)
        assertEquals(COLLECTION_TAG, assertNotNull(collectionRepo.findById(created.id, OwnerScope.All)).tag)
    }

    @Test
    fun `update collection tag rejects a blank tag`() = runTest {
        val created = assertNotNull(collectionRepo.createIfTagFree(COLLECTION_TAG, ownerId = tester.id, ownerEmail = tester.email))

        for (blank in listOf("", " ", "\t")) {
            val result = service.updateCollectionTag(created.id, blank, policy.scopeFor(tester))

            assertIs<ServiceResult.Error>(result)
        }
        assertEquals(COLLECTION_TAG, assertNotNull(collectionRepo.findById(created.id, OwnerScope.All)).tag)
    }

    @Test
    fun `update collection tag bumps updatedAt`() = runTest {
        val day = Instant.parse("2026-08-01T00:00:00Z")
        val created = assertNotNull(collectionRepo.createIfTagFree(Collection(id = "id-1", tag = COLLECTION_TAG, ownerEmail = tester.email, createdAt = day, updatedAt = day), ownerId = tester.id))

        service.updateCollectionTag(created.id, "renamed", policy.scopeFor(tester))

        val found = assertNotNull(collectionRepo.findById(created.id, OwnerScope.All))
        assertEquals(day, found.createdAt)
        assertTrue(found.updatedAt > day, "updatedAt was ${found.updatedAt}")
    }

    private fun orchestratorService() = OrchestratorService(
        runRepo = mockk(relaxed = true),
        batchRepo = mockk(relaxed = true),
        buildRepo = mockk(relaxed = true),
        collectionRepo = collectionRepo,
        configRepo = configRepo,
        taskInstanceRepo = mockk(relaxed = true),
        executionValidationMemoryRepo = mockk(relaxed = true),
        teamCityClient = mockk(relaxed = true),
    )
}
