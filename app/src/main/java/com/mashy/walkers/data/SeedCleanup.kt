package com.mashy.walkers.data

/**
 * B2 (QA #3): one-time cleanup of the fictional Community content
 * older builds seeded on fresh installs — three posts by invented
 * walkers and three groups (g1–g3) with invented rosters, one of
 * them auto-joined. Fresh installs no longer seed any of it
 * (Repository.ensureSeeded); this policy identifies the already-
 * seeded rows on existing installs so they can be deleted exactly
 * once. It is a pure predicate over stored rows, so it is unit
 * testable and idempotent: after the cleanup no row matches, and
 * running it again deletes nothing.
 *
 * Safety: a row is deleted only on an EXACT match of the full seed
 * shape. A post must carry a seeded author AND the seeded text,
 * must not be the user's own post ([PostEntity.isMine] — a user who
 * happens to share a seeded name, or who typed the same sentence,
 * keeps their post), must have no author id, and must carry no
 * walk stats/link (seed posts were plain text). A group must be
 * one of g1–g3 with the seeded name, area and roster (or the blank
 * roster pre-v6 seeds had). Anything the user wrote or created can
 * never match, so user content is never deleted. Comments/messages
 * the user wrote are not touched at all.
 */
object SeedCleanup {

    /** Seeded group rosters (v6): comma-separated Seed.WALKERS ids. */
    val GROUP_ROSTERS = mapOf(
        "g1" to "sara,tarek,omar,huda",
        "g2" to "omar,yasmin,karim,nourhan",
        "g3" to "sara,huda,karim"
    )

    private val seededPostKeys: Set<Pair<String, String>> =
        Seed.POSTS.map { (_, author, text) -> author to text }.toSet()

    private val seededGroups: Map<String, Pair<String, String>> =
        Seed.GROUPS.associate { (id, name, area) -> id to (name to area) }

    private val seededRoutes: Set<Triple<String, String, Double>> =
        Seed.ROUTES.toSet()

    fun isSeededPost(post: PostEntity): Boolean =
        !post.isMine &&
            post.authorId.isBlank() &&
            post.steps == null &&
            post.distanceKm == null &&
            post.kcal == null &&
            post.walkId == null &&
            (post.author to post.text) in seededPostKeys

    fun isSeededGroup(group: GroupEntity): Boolean {
        val (name, area) = seededGroups[group.id] ?: return false
        if (group.name != name || group.area != area) return false
        // The roster is either the seeded one or blank (pre-v6 seed,
        // before memberIds existed). Any other roster means the row
        // was changed by a path that is not the seed — keep it.
        return group.memberIds.isBlank() || group.memberIds == GROUP_ROSTERS[group.id]
    }

    fun postsToDelete(posts: List<PostEntity>): List<PostEntity> =
        posts.filter { isSeededPost(it) }

    fun groupsToDelete(groups: List<GroupEntity>): List<GroupEntity> =
        groups.filter { isSeededGroup(it) }

    /**
     * FINAL-3 (FIX-M51 #3): a route row is the fabricated seed only
     * on an exact name + area + distance match with no recorded
     * points (the seed inserted pointsJson = null). A route the
     * user imported/saved with real points — even under a seed
     * name — is kept.
     */
    fun isSeededRoute(route: RouteEntity): Boolean =
        route.pointsJson.isNullOrBlank() &&
            Triple(route.name, route.area, route.distanceKm) in seededRoutes

    fun routesToDelete(routes: List<RouteEntity>): List<RouteEntity> =
        routes.filter { isSeededRoute(it) }
}
