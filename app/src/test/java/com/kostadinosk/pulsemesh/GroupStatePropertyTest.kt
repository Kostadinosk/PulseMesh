// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.model.GroupKey
import com.kostadinosk.pulsemesh.model.GroupMember
import com.kostadinosk.pulsemesh.model.GroupState
import com.kostadinosk.pulsemesh.model.MAX_KEY_NUMBER
import com.kostadinosk.pulsemesh.model.MAX_MEMBER_NUMBER
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Phones that miss, repeat and reorder each other's changes end with the same group. */
class GroupStatePropertyTest {

    private class Packet(val from: String, val to: String, val state: GroupState, val isLeave: Boolean = false)

    /** [seed] decides everything, so that a failure can be run again. */
    private class World(val seed: Int, val hostile: String? = null, val noAddingByRemoved: Boolean = false) {
        val random = Random(seed)
        val phones = sortedMapOf<String, GroupState>()
        val queue = mutableListOf<Packet>()
        /** Every key somebody has seen, also when they did not take it. */
        val seen = HashMap<String, MutableSet<String>>()
        /** The state of a member who knows more is sent back, as the app does. */
        var answers = true
        val left = mutableSetOf<String>()
        /** Old IDs: no phone uses them any more. */
        private val replaced = mutableMapOf<String, String>()
        private var next = 0

        fun id() = "%016X".format(0x1000_0000_0000_0000L + (random.nextLong(1L shl 40) shl 12) + ++next)
        fun newKey() = "%08x%06d".format(random.nextInt(), ++next)
        fun see(id: String, state: GroupState) = state.keys.forEach { seen.getOrPut(id) { mutableSetOf() }.add(it.text) }

        fun start(n: Int) {
            val ids = List(n) { id() } + listOfNotNull(hostile)
            val state = GroupState.of(ids, newKey(), "Team", 1, 1)
            ids.forEach { phones[it] = state; see(it, state) }
        }

        /** What a phone sends: never a key that somebody who is out was given. */
        fun send(from: String, to: Collection<String>) {
            val mine = phones.getValue(from)
            val wire = mine.copy(keys = listOfNotNull(mine.key))
            to.filter { it != from }.forEach { queue += Packet(from, it, wire); see(it, wire) }
        }

        fun publish(from: String, state: GroupState) {
            phones[from] = state
            see(from, state)
            send(from, state.inFull)
        }

        /** Before a phone writes a message, it has a key that only members have. */
        fun write(from: String) {
            val mine = phones.getValue(from)
            if (!mine.isIn(from)) return
            if (mine.key == null) publish(from, mine.withNewKey(newKey(), from)!!)
        }

        fun deliver(p: Packet) {
            val mine = phones[p.to]
            if (p.to == hostile) return
            if (p.to in left || p.to in replaced) return
            if (mine == null) {
                if (p.state.isIn(p.from) && p.state.isIn(p.to) && !p.isLeave) phones[p.to] = GroupState().merged(p.state, "")
                return
            }
            if (!mine.isIn(p.to)) return
            if (!mine.isIn(p.from)) {
                mine.goodbyeTo(p.from)?.let { queue += Packet(p.to, p.from, it) }
                return
            }
            val after = mine.merged(p.state, p.from)
            phones[p.to] = after
            if (answers && after.isAheadOf(p.state) && after.isIn(p.from) && random.nextInt(3) > 0) send(p.to, listOf(p.from))
        }

        fun honest() = phones.keys.filter { it != hostile && it !in left && phones.getValue(it).isIn(it) }

        fun change() {
            val who = honest().randomOrNull(random) ?: return
            val mine = phones.getValue(who)
            fun others() = mine.inFull.filter { it != who }
            val kind = random.nextInt(8)
            if (noAddingByRemoved && kind <= 4) {
                // Whoever adds is a member for everyone, and whoever removes knows everyone whom the others added.
                val all = phones.values.flatMap { it.members.entries }
                if (all.any { (_, m) -> m.id == who && !m.isIn }) return
                if (kind in 2..3 && all.any { (first, m) -> (mine.members[first]?.number ?: 0) < m.number }) return
            }
            when (kind) {
                0, 1 -> publish(who, (mine.added(id(), who) ?: return).withNewKey(newKey(), who) ?: return)
                2, 3 -> others().randomOrNull(random)?.let { publish(who, mine.removed(it, who).withNewKey(newKey(), who) ?: return) }
                4 -> mine.members.values.filter { !it.isIn && it.id != hostile }.randomOrNull(random)
                    ?.let { publish(who, (mine.added(it.id, who) ?: return).withNewKey(newKey(), who) ?: return) }
                5 -> publish(who, mine.withNewKey(newKey(), who) ?: return)
                6 -> {
                    val out = mine.removed(who, who).copy(keys = emptyList())
                    mine.inFull.filter { it != who }.forEach { queue += Packet(who, it, out, isLeave = true) }
                    left += who
                }
                7 -> replace(others().randomOrNull(random) ?: return)
            }
        }

        /** The proof reaches some of the phones only. */
        private fun replace(old: String) {
            if (old == hostile || old in left || old in replaced) return
            val new = id()
            replaced[old] = new
            phones.remove(old)?.let { phones[new] = it.withNewId(old, new) }
            seen[new] = seen[old] ?: mutableSetOf()
            phones.keys.filter { it != new && it != hostile && random.nextBoolean() }
                .forEach { phones[it] = phones.getValue(it).withNewId(old, new) }
        }

        fun attack() {
            val m = hostile ?: return
            val base = phones.values.random(random)
            val members = base.members.toMutableMap()
            repeat(random.nextInt(1, 5)) {
                val id = members.keys.random(random)
                val number = listOf(0, 1, 2, 3, random.nextInt(50), MAX_MEMBER_NUMBER, MAX_MEMBER_NUMBER - 1, Int.MAX_VALUE - 1).random(random)
                // A second identity of theirs is a member of its own (see the report), so they only take others' names.
                val now = if (random.nextInt(4) == 0) m else id
                members[id] = GroupMember(number, now, if (now == id) 0 else random.nextInt(1, 12_000), m)
            }
            if (random.nextBoolean()) members[m] = GroupMember(MAX_MEMBER_NUMBER - 1, m)
            val known = seen[m].orEmpty()
            val text = if (known.isEmpty() || random.nextBoolean()) newKey() else known.random(random)
            seen.getOrPut(m) { mutableSetOf() }.add(text)
            val number = listOf(1, random.nextInt(1, 20), MAX_KEY_NUMBER).random(random)
            val table = GroupState(members)
            val state = table.copy(keys = listOf(GroupKey(text, number, table.outs, m)), name = "Mine", nameNumber = random.nextInt(3))
            phones.keys.filter { it != m }.shuffled(random).take(random.nextInt(1, 4)).forEach { queue += Packet(m, it, state) }
        }

        fun run(steps: Int) {
            repeat(steps) {
                if (random.nextInt(3) == 0) change()
                if (hostile != null && random.nextInt(4) == 0) attack()
                if (random.nextInt(6) == 0) honest().randomOrNull(random)?.let { write(it) }
                repeat(random.nextInt(4)) {
                    if (queue.isEmpty()) return@repeat
                    val p = queue.random(random)
                    // Taken: lost for ever. Otherwise it may come again, much later.
                    when (random.nextInt(5)) { 0 -> queue.remove(p); 1 -> deliver(p); else -> { queue.remove(p); deliver(p) } }
                }
                if (queue.size > 400) queue.subList(0, 200).clear()
            }
        }

        /** Each member writes once and is heard by all the members they know. Nobody answers. */
        private fun everyoneWrites() {
            for (from in phones.keys.toList()) {
                if (from == hostile || from in left || !phones.getValue(from).isIn(from)) continue
                write(from)
                queue.clear()
                send(from, phones.getValue(from).inFull)
                while (queue.isNotEmpty()) deliver(queue.removeAt(0))
            }
        }

        /** Until it changes nothing: somebody can hear only now of a member who was added while they were away. */
        fun everyoneHearsEveryone(): Int {
            queue.clear()
            answers = false
            // That includes the proof of a new ID, which phones may have missed so far.
            replaced.forEach { (old, new) -> phones.keys.filter { it != hostile }.forEach { phones[it] = phones.getValue(it).withNewId(old, new) } }
            for (round in 1..8) {
                val before = phones.toMap()
                everyoneWrites()
                if (before.size == phones.size && before.all { (id, state) -> phones[id]?.members == state.members && phones[id]?.key?.text == state.key?.text }) {
                    return round - 1
                }
            }
            throw AssertionError("seed $seed goes on for ever")
        }

        /**
         * Phones that count each other as members have the same group. Returns false if there are others too: two
         * members who removed each other, each heard by some, or somebody whom only a phone that is out had added.
         * Such phones refuse each other's packets, as they refuse those of anyone who was removed.
         */
        fun check(): Boolean {
            val here = "seed $seed"
            val all = honest()
            for (p in all) {
                val mine = phones.getValue(p)
                assertNotNull("$here key of $p", mine.key)
                for (q in all) {
                    val other = phones.getValue(q)
                    if (p == q || !mine.isIn(q) || !other.isIn(p)) continue
                    assertEquals("$here members of $p and $q", mine.inIds, other.inIds)
                    assertEquals("$here everyone of $p and $q", mine.members.keys, other.members.keys)
                    assertEquals("$here name of $p and $q", mine.name, other.name)
                    assertEquals("$here key of $p and $q", mine.key!!.text, other.key!!.text)
                }
                // A member can give away any key, so what others hold is known only once the hostile one is out.
                if (hostile != null && mine.isIn(hostile)) continue
                for ((first, m) in mine.members) {
                    if (m.isIn) assertTrue("$here $first is missing", mine.isIn(m.id)) else
                        assertTrue("$here ${m.id} is out and has the key", mine.isIn(m.id) || mine.key!!.text !in seen[m.id].orEmpty())
                }
            }
            return all.all { p -> all.all { phones.getValue(p).isIn(it) } }
        }
    }

    private fun assertMostlyWhole(whole: Int, of: Int, atLeast: Int) {
        println("$whole of $of runs ended as one group")
        assertTrue("$whole of $of", whole * 100 >= of * atLeast)
    }

    @Test
    fun phonesThatMissChangesEndWithTheSameGroup() {
        var whole = 0
        val rounds = HashMap<Int, Int>()
        for (seed in 1..6000) {
            val w = World(seed)
            w.start(3 + seed % 4)
            w.run(40)
            rounds.merge(w.everyoneHearsEveryone(), 1, Int::plus)
            if (w.check()) whole++
        }
        println("rounds needed: ${rounds.toSortedMap()}")
        assertMostlyWhole(whole, 6000, 60)
    }

    /**
     * Most groups that do not end as one above have someone in them who was added by a member the others were just
     * removing: nobody can tell that from a removed member who brings somebody in. What is left here is an addition
     * that nobody heard of before the one who made it left.
     */
    @Test
    fun nearlyAllEndAsOneGroupIfNobodyAddsWhileBeingRemoved() {
        var whole = 0
        for (seed in 1..6000) {
            val w = World(seed, noAddingByRemoved = true)
            w.start(3 + seed % 4)
            w.run(40)
            w.everyoneHearsEveryone()
            if (w.check()) whole++
        }
        assertMostlyWhole(whole, 6000, 95)
    }

    @Test
    fun aHostileMemberIsOutOnceRemovedWhateverTheySend() {
        val m = "ABCDEF0123456789"
        var whole = 0
        for (seed in 1..6000) {
            val w = World(seed, m)
            w.start(3 + seed % 4)
            w.run(25)
            val remover = w.honest().filter { w.phones.getValue(it).isIn(m) }.randomOrNull(w.random)
            if (remover != null) {
                val state = w.phones.getValue(remover)
                w.publish(remover, state.removed(m, remover).withNewKey(w.newKey(), remover)!!)
            }
            // They go on, also with phones that have not heard of it.
            w.run(25)
            w.everyoneHearsEveryone()
            val isOneGroup = w.check()
            // Somebody who knows of the removal is still in the group to tell it.
            if (!isOneGroup || w.honest().none { w.phones.getValue(it).members[m]?.isIn == false }) continue
            whole++
            w.honest().forEach { assertTrue("seed $seed the hostile member is back for $it", !w.phones.getValue(it).isIn(m)) }
        }
        assertMostlyWhole(whole, 6000, 40)
    }

    @Test
    fun mergingDoesNotDependOnOrderOrRepetition() {
        for (seed in 1..3000) {
            val w = World(seed)
            w.start(4)
            w.run(20)
            val states = w.phones.values.toList()
            fun all(order: List<GroupState>) = order.fold(GroupState()) { a, b -> a.merged(b, "") }
            val one = all(states)
            val two = all(states.shuffled(w.random) + states.shuffled(w.random))
            assertEquals("seed $seed", one.members, two.members)
            assertEquals("seed $seed", one.name, two.name)
            assertEquals("seed $seed", one.members, GroupState.membersOf(one.membersText())!!.mapValues { (k, v) ->
                v.copy(by = one.members.getValue(k).by)
            })
        }
    }

    // --- One rule at a time ----------------------------------------------------------------------

    private val a = "AAAAAAAAAAAA0001"
    private val b = "BBBBBBBBBBBB0002"
    private val c = "CCCCCCCCCCCC0003"
    private fun start(vararg ids: String) = GroupState.of(ids.toList(), "k0", "Team")

    @Test
    fun aRemovalWinsOverAnyNumberOfChangesByOneWhoMissedIt() {
        val known = start(a, b, c)
        val removed = known.removed(c, a).withNewKey("k1", a)!!
        var other = known
        repeat(40) { other = other.withNewKey("x$it", b)!! }
        val merged = removed.merged(other, b)
        assertEquals(listOf(a, b), merged.inIds)
        assertEquals("k1", merged.key!!.text)
        assertEquals(listOf(a, b), other.merged(removed, a).inIds)
    }

    @Test
    fun aKeyWithTheHighestNumberDiesWithTheRemovalOfItsMaker() {
        val state = start(a, b, c)
        val hostile = state.copy(keys = listOf(GroupKey("evil", MAX_KEY_NUMBER, state.outs, c)))
        val after = state.merged(hostile, c)
        assertEquals("evil", after.key!!.text)
        assertEquals(null, after.withNewKey("k1", a))
        val free = after.removed(c, a)
        assertEquals(null, free.key)
        assertEquals(1, free.withNewKey("k1", a)!!.key!!.number)
    }

    @Test
    fun nobodyBecomesAMemberThroughTheirOwnPacket() {
        val state = start(a, b).removed(b, a)
        val claim = GroupState(mapOf(b to GroupMember(3, b), c to GroupMember(1, b, 1), a to GroupMember(1, a)))
        assertEquals(listOf(a), state.merged(claim, b).inIds)
        assertEquals("it can leave", listOf(a), start(a, b).merged(GroupState(mapOf(b to GroupMember(2, b))), b).inIds)
    }

    @Test
    fun aNewIdNeitherUndoesARemovalNorIsUndone() {
        val before = start(a, b, c)
        val replaced = before.withNewId(b, "B0B0B0B0B0B00004")
        assertEquals(replaced.inIds, replaced.merged(before.withNewKey("k1", c)!!, c).inIds)
        assertEquals(listOf(a, c), before.removed(b, a).merged(replaced, c).inIds)
        assertEquals(null, replaced.key)
    }

    @Test
    fun fourCharactersOfAnOldGroupBecomeOnePerson() {
        val old = start(a, "0002")
        val proven = old.withProven("0002", b)
        assertEquals(listOf(a, b), proven.inIds)
        assertEquals("the four characters bring nobody back", listOf(a), proven.removed(b, a).merged(old, a).inIds)
        assertEquals("removed as four characters", listOf(a), proven.merged(old.removed("0002", a), a).inIds)
    }

    @Test
    fun whoIsOutHearsOnlyThat() {
        val state = start(a, b, c).removed(b, a)
        assertEquals(setOf(b), state.goodbyeTo(b)!!.members.keys)
        assertEquals("", state.goodbyeTo(b)!!.name)
        assertEquals(listOf<GroupKey>(), state.goodbyeTo(b)!!.keys)
        assertEquals(null, state.goodbyeTo(c))
        assertEquals(null, state.goodbyeTo("DDDDDDDDDDDD0004"))
        assertTrue(!start(a, b, c).merged(state.goodbyeTo(b)!!, a).isIn(b))
    }

    @Test
    fun aMalformedTableIsRefused() {
        listOf("x", "$a,$a", "$a:x", "$a:9999999999", "$a>0002@1", "a").forEach { assertEquals(it, null, GroupState.membersOf(it)) }
    }
}
