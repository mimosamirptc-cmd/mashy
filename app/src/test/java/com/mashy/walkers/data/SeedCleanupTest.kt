package com.mashy.walkers.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * B2 (QA #3): fresh installs seed no fictional posts/groups, and the
 * one-time cleanup deletes only the exact seeded rows while keeping
 * anything the user wrote. Repository.ensureSeeded no longer inserts
 * Seed.POSTS / Seed.GROUPS at all; the cleanup selection is the pure
 * [SeedCleanup] policy tested here.
 */
class SeedCleanupTest {

    private fun seededPosts(): List<PostEntity> =
        Seed.POSTS.mapIndexed { i, (_, author, text) ->
            PostEntity(id = (i + 1).toLong(), author = author, text = text, time = 1000L)
        }

    private fun seededGroups(): List<GroupEntity> =
        Seed.GROUPS.map { (id, name, area) ->
            val roster = SeedCleanup.GROUP_ROSTERS[id].orEmpty()
            GroupEntity(
                id = id, name = name, area = area,
                memberCount = roster.split(",").size + if (id == "g1") 1 else 0,
                joined = id == "g1", memberIds = roster
            )
        }

    @Test
    fun freshInstall_noPostsOrGroupsToClean() {
        // A fresh install starts with empty tables and ensureSeeded
        // inserts no posts/groups, so cleanup finds nothing.
        assertTrue(SeedCleanup.postsToDelete(emptyList()).isEmpty())
        assertTrue(SeedCleanup.groupsToDelete(emptyList()).isEmpty())
    }

    @Test
    fun cleanup_deletesExactlyTheSeededPostsAndGroups() {
        assertEquals(3, SeedCleanup.postsToDelete(seededPosts()).size)
        assertEquals(3, SeedCleanup.groupsToDelete(seededGroups()).size)
        // Idempotent: a second run over what remains deletes nothing.
        val remainingPosts = seededPosts() - SeedCleanup.postsToDelete(seededPosts()).toSet()
        val remainingGroups = seededGroups() - SeedCleanup.groupsToDelete(seededGroups()).toSet()
        assertTrue(SeedCleanup.postsToDelete(remainingPosts).isEmpty())
        assertTrue(SeedCleanup.groupsToDelete(remainingGroups).isEmpty())
    }

    @Test
    fun cleanup_keepsUserPosts() {
        val mine = PostEntity(
            id = 10, author = "Mahmoud", text = "My own walk today",
            time = 2000L, isMine = true
        )
        // Same name AND same text as a seed post, but the user's own.
        val mineSameText = PostEntity(
            id = 11, author = Seed.POSTS[0].second, text = Seed.POSTS[0].third,
            time = 2000L, isMine = true
        )
        // A real walk post by someone else carries stats/link.
        val walkPost = PostEntity(
            id = 12, author = Seed.POSTS[1].second, text = Seed.POSTS[1].third,
            steps = 5000, distanceKm = 3.5, time = 2000L, walkId = 7L
        )
        val all = seededPosts() + listOf(mine, mineSameText, walkPost)
        val kept = all - SeedCleanup.postsToDelete(all).toSet()
        assertEquals(listOf(10L, 11L, 12L), kept.map { it.id })
    }

    @Test
    fun cleanup_keepsUserGroupsAndChangedSeedGroups() {
        val mine = GroupEntity(id = "custom-1", name = "My group", area = "Haram")
        // A g1 row whose roster was changed by another path is kept.
        val changed = seededGroups()[0].copy(memberIds = "someone-real")
        // A g2 row with a different name is not the seed row.
        val renamed = seededGroups()[1].copy(name = "Renamed by user")
        val all = seededGroups() + listOf(mine, changed, renamed)
        val kept = all - SeedCleanup.groupsToDelete(all).toSet()
        assertEquals(listOf("custom-1", "g1", "g2"), kept.map { it.id })
    }

    @Test
    fun cleanup_deletesPreV6SeedGroupsWithBlankRoster() {
        val blank = seededGroups().map { it.copy(memberIds = "", memberCount = 24) }
        assertEquals(3, SeedCleanup.groupsToDelete(blank).size)
    }
}
