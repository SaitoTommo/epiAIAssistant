package com.phoneai.base.mcp

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class UserSkillVersionsTest {
    @Test fun restoreIncludesTemplatesAndRemovesNewFiles() {
        val root = Files.createTempDirectory("phoneai-skills").toFile()
        try {
            val dir = File(root, "user_skills/grocery").apply { mkdirs() }
            File(dir, "skill.md").writeText("old instructions")
            File(dir, "templates").mkdirs(); File(dir, "templates/card.html").writeText("old card")
            val store = UserSkillVersions(root); val before = store.snapshot("grocery")
            File(dir, "skill.md").writeText("new instructions")
            File(dir, "templates/card.html").writeText("new card")
            File(dir, "templates/extra.html").writeText("extra")
            store.restore(before.id, store.fingerprint("grocery"))
            assertEquals("old instructions", File(dir, "skill.md").readText())
            assertEquals("old card", File(dir, "templates/card.html").readText())
            assertFalse(File(dir, "templates/extra.html").exists())
        } finally { root.deleteRecursively() }
    }
    @Test fun newerChangesPreventRollbackAndNewSkillCanBeUndone() {
        val root = Files.createTempDirectory("phoneai-skills").toFile()
        try {
            val store = UserSkillVersions(root); val before = store.snapshot("new-skill")
            val dir = File(root, "user_skills/new-skill").apply { mkdirs() }
            File(dir, "skill.md").writeText("v1"); val expected = store.fingerprint("new-skill")
            File(dir, "skill.md").writeText("v2")
            assertThrows(IllegalArgumentException::class.java) { store.restore(before.id, expected) }
            assertEquals("v2", File(dir, "skill.md").readText())
            store.restore(before.id, store.fingerprint("new-skill")); assertFalse(dir.exists())
            assertThrows(IllegalArgumentException::class.java) { store.snapshot("../escape") }
        } finally { root.deleteRecursively() }
    }
}
