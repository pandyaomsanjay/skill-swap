package com.example.sgp

import org.junit.Assert.*
import org.junit.Test

class SkillManagementUnitTest {

    @Test
    fun testSkillOwnershipVerification() {
        val skill = Skill(
            id = "skill_123",
            userId = "alice@example.com",
            title = "Kotlin Programming",
            category = "Technology",
            credits = 50
        )

        assertTrue("Exact match should be owned", skill.isOwnedBy("alice@example.com"))
        assertTrue("Case insensitive match should be owned", skill.isOwnedBy("ALICE@EXAMPLE.COM"))
        assertTrue("Mixed case match should be owned", skill.isOwnedBy("Alice@Example.Com"))
        assertFalse("Different user should not be owner", skill.isOwnedBy("bob@example.com"))
        assertFalse("Blank email should not be owner", skill.isOwnedBy(""))
        assertFalse("Blank whitespace email should not be owner", skill.isOwnedBy("   "))
    }

    @Test
    fun testSkillActiveAndDeletedDefaults() {
        val skill = Skill(
            id = "skill_new",
            userId = "alice@example.com",
            title = "Android Development"
        )

        assertTrue("New skill should default to active", skill.isActive)
        assertFalse("New skill should default to not deleted", skill.isDeleted)
        assertNull("Deactivated timestamp should default to null", skill.deactivatedAt)
    }

    @Test
    fun testSkillArchivalState() {
        val now = System.currentTimeMillis()
        val archivedSkill = Skill(
            id = "skill_archived",
            userId = "alice@example.com",
            title = "Archived Notes",
            isActive = false,
            isDeleted = true,
            deactivatedAt = now
        )

        assertFalse("Archived skill must not be active", archivedSkill.isActive)
        assertTrue("Archived skill must be marked deleted", archivedSkill.isDeleted)
        assertEquals(now, archivedSkill.deactivatedAt)
    }

    @Test
    fun testTradeReferencesResourceInDifferentRoles() {
        val skillId = "res_target_42"

        // 1. Requested resource
        val tradeAsRequested = Trade(
            id = "t1",
            requesterId = "alice@example.com",
            receiverId = "bob@example.com",
            requestedResourceId = skillId
        )
        assertTrue(SkillManager.tradeReferencesResource(tradeAsRequested, skillId))

        // 2. Offered resource
        val tradeAsOffered = Trade(
            id = "t2",
            requesterId = "bob@example.com",
            receiverId = "alice@example.com",
            offeredResourceId = skillId
        )
        assertTrue(SkillManager.tradeReferencesResource(tradeAsOffered, skillId))

        // 3. Counter requested resource
        val tradeAsCounterRequested = Trade(
            id = "t3",
            requesterId = "charlie@example.com",
            receiverId = "alice@example.com",
            counterRequestedResourceId = skillId
        )
        assertTrue(SkillManager.tradeReferencesResource(tradeAsCounterRequested, skillId))

        // 4. Counter offered resource
        val tradeAsCounterOffered = Trade(
            id = "t4",
            requesterId = "david@example.com",
            receiverId = "alice@example.com",
            counterOfferedResourceId = skillId
        )
        assertTrue(SkillManager.tradeReferencesResource(tradeAsCounterOffered, skillId))

        // 5. Unrelated trade
        val unrelatedTrade = Trade(
            id = "t6",
            requesterId = "user1@example.com",
            receiverId = "user2@example.com",
            requestedResourceId = "other_resource",
            offeredResourceId = "another_resource"
        )
        assertFalse(SkillManager.tradeReferencesResource(unrelatedTrade, skillId))
    }

    @Test
    fun testActiveTradeStatusClassification() {
        // Active statuses
        assertTrue(SkillManager.isTradeActive(TradeStatus.PENDING.value))
        assertTrue(SkillManager.isTradeActive(TradeStatus.COUNTER_PROPOSED.value))
        assertTrue(SkillManager.isTradeActive(TradeStatus.ACCEPTED.value))
        assertTrue(SkillManager.isTradeActive(TradeStatus.SCHEDULE_FINALIZED.value))

        // Terminal / historical statuses
        assertFalse(SkillManager.isTradeActive(TradeStatus.COMPLETED.value))
        assertFalse(SkillManager.isTradeActive(TradeStatus.CANCELLED.value))
        assertFalse(SkillManager.isTradeActive(TradeStatus.REJECTED.value))
        assertFalse(SkillManager.isTradeActive(TradeStatus.EXPIRED.value))

        // Null / blank / unknown fallback to PENDING
        assertTrue(SkillManager.isTradeActive(null))
        assertTrue(SkillManager.isTradeActive(""))
    }

    @Test
    fun testValidateSkillInput() {
        // Valid
        val valid = SkillManager.validateSkillInput(
            title = "Machine Learning Notes",
            description = "Detailed notes on neural networks and backprop.",
            category = "Technology",
            credits = 25
        )
        assertTrue(valid.isSuccess)

        // Empty title
        val emptyTitle = SkillManager.validateSkillInput(
            title = "   ",
            description = "Some description",
            category = "Technology",
            credits = 10
        )
        assertTrue(emptyTitle.isFailure)
        assertEquals("Title cannot be empty", emptyTitle.exceptionOrNull()?.message)

        // Empty description
        val emptyDesc = SkillManager.validateSkillInput(
            title = "Valid Title",
            description = "   ",
            category = "Technology",
            credits = 10
        )
        assertTrue(emptyDesc.isFailure)
        assertEquals("Description cannot be empty", emptyDesc.exceptionOrNull()?.message)

        // Empty category
        val emptyCategory = SkillManager.validateSkillInput(
            title = "Valid Title",
            description = "Valid description",
            category = "",
            credits = 10
        )
        assertTrue(emptyCategory.isFailure)
        assertEquals("Category cannot be empty", emptyCategory.exceptionOrNull()?.message)

        // Negative credits
        val negCredits = SkillManager.validateSkillInput(
            title = "Valid Title",
            description = "Valid description",
            category = "Technology",
            credits = -5
        )
        assertTrue(negCredits.isFailure)
        assertEquals("Credits cannot be negative", negCredits.exceptionOrNull()?.message)

        // Zero credits is valid (free resource)
        val zeroCredits = SkillManager.validateSkillInput(
            title = "Free Book",
            description = "Public domain book",
            category = "Education",
            credits = 0
        )
        assertTrue(zeroCredits.isSuccess)
    }

    @Test
    fun testDiscoveryAndSelectionFiltering() {
        val skillActive1 = Skill(id = "s1", title = "Active 1", isActive = true, isDeleted = false)
        val skillActive2 = Skill(id = "s2", title = "Active 2", isActive = true, isDeleted = false)
        val skillDeactivated = Skill(id = "s3", title = "Deactivated", isActive = false, isDeleted = false)
        val skillDeleted = Skill(id = "s4", title = "Deleted", isActive = true, isDeleted = true)
        val skillBothInactiveAndDeleted = Skill(id = "s5", title = "Archived", isActive = false, isDeleted = true)

        val allSkills = listOf(skillActive1, skillActive2, skillDeactivated, skillDeleted, skillBothInactiveAndDeleted)

        val filtered = allSkills.filter { it.isActive && !it.isDeleted }

        assertEquals(2, filtered.size)
        assertTrue(filtered.contains(skillActive1))
        assertTrue(filtered.contains(skillActive2))
        assertFalse(filtered.contains(skillDeactivated))
        assertFalse(filtered.contains(skillDeleted))
        assertFalse(filtered.contains(skillBothInactiveAndDeleted))
    }
}
