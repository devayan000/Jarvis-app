package com.jarvis.assistant.security.cyberlab

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Locale

/**
 * Skill pack loader: data-only, validated, versioned packages of guidance
 * (title, prompt, checklist, tags) with an integrity hash and rollback.
 * Packs can never carry code: executable markers are rejected on import.
 */
class SkillPackLoader(context: Context) {

    data class Skill(
        val id: String,
        val title: String,
        val prompt: String,
        val checklist: List<String>,
        val tags: List<String>
    )

    data class Pack(
        val id: String,
        val name: String,
        val version: Int,
        val sha256: String,
        val installedAt: Long,
        val active: Boolean,
        val skills: List<Skill>
    )

    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun packs(): List<Pack> = read().filter { it.active }.sortedBy { it.name }

    fun history(): List<Pack> = read().sortedByDescending { it.installedAt }

    fun importPack(json: String): Pair<Pack?, String> {
        if (json.trim().isEmpty()) return null to "Paste the pack JSON first."
        val parsed = runCatching { JSONObject(json) }.getOrNull() ?: return null to "That is not valid JSON."
        val name = parsed.optString("name").trim()
        if (name.isEmpty()) return null to "A pack name is required."
        if (name.length > 60) return null to "The pack name is too long."
        val skillsArray = parsed.optJSONArray("skills") ?: return null to "The pack needs a skills array."
        if (skillsArray.length() == 0) return null to "The pack has no skills."
        if (skillsArray.length() > MAX_SKILLS) return null to "A pack can hold at most " + MAX_SKILLS + " skills."

        val skills = ArrayList<Skill>()
        for (index in 0 until skillsArray.length()) {
            val item = skillsArray.optJSONObject(index) ?: return null to "Skill " + (index + 1) + " is not an object."
            val title = item.optString("title").trim()
            if (title.isEmpty()) return null to "Skill " + (index + 1) + " needs a title."
            val prompt = item.optString("prompt").trim()
            if (prompt.isEmpty()) return null to "Skill " + (index + 1) + " needs a prompt."
            if (prompt.length > MAX_PROMPT) return null to "Skill " + (index + 1) + " prompt is too long."
            val marker = unsafeMarker(title + " " + prompt)
            if (marker != null) return null to "Skill " + (index + 1) + " rejected: " + marker
            skills.add(
                Skill(
                    id = title.toLowerCase(Locale.ROOT).replace(" ", "-"),
                    title = title,
                    prompt = prompt,
                    checklist = readStrings(item.optJSONArray("checklist"), MAX_CHECKLIST),
                    tags = readStrings(item.optJSONArray("tags"), MAX_TAGS)
                )
            )
        }

        val canonical = canonicalJson(name, skills)
        val existing = read()
        val previous = existing.filter { it.name.equals(name, ignoreCase = true) }.maxByOrNull { it.version }
        val version = (previous?.version ?: 0) + 1
        val pack = Pack(
            id = name.toLowerCase(Locale.ROOT).replace(" ", "-") + "-v" + version,
            name = name,
            version = version,
            sha256 = sha256(canonical),
            installedAt = System.currentTimeMillis(),
            active = true,
            skills = skills
        )
        val updated = existing.map { if (it.name.equals(name, ignoreCase = true)) it.copy(active = false) else it } + pack
        write(updated)
        return pack to "Installed " + pack.name + " v" + pack.version + " with " + skills.size + " skill(s)."
    }

    fun rollback(id: String): Pair<Pack?, String> {
        val all = read()
        val target = all.firstOrNull { it.id == id } ?: return null to "That pack is not installed."
        val previous = all.filter { it.name.equals(target.name, ignoreCase = true) && it.version < target.version }
            .maxByOrNull { it.version }
        if (previous == null) return target to "No earlier version of " + target.name + " to roll back to."
        write(all.map { if (it.name.equals(target.name, ignoreCase = true)) it.copy(active = it.id == previous.id) else it })
        return previous to "Rolled back to " + target.name + " v" + previous.version + "."
    }

    fun delete(id: String) {
        val all = read()
        val target = all.firstOrNull { it.id == id } ?: return
        write(all.filterNot { it.name.equals(target.name, ignoreCase = true) })
    }

    private fun readStrings(array: JSONArray?, limit: Int): List<String> {
        if (array == null) return emptyList()
        val list = ArrayList<String>()
        for (index in 0 until array.length()) {
            if (list.size >= limit) break
            val value = array.optString(index).trim()
            if (value.isNotEmpty()) list.add(if (value.length > 200) value.substring(0, 200) else value)
        }
        return list
    }

    private fun unsafeMarker(text: String): String? {
        val markers = listOf(
            "runtime.getruntime", "processbuilder", "system.exit", "eval(", "subprocess",
            "class ", "fun ", "import ", "script", "javascript:", "sudo", "su -", "rm -rf", "chmod ", "curl ", "wget "
        )
        val lowered = text.toLowerCase(Locale.ROOT)
        markers.forEach { marker -> if (lowered.contains(marker)) return "packs are guidance only and cannot carry code or commands (" + marker.trim() + ")" }
        return null
    }

    private fun canonicalJson(name: String, skills: List<Skill>): String {
        val root = JSONObject()
        root.put("name", name)
        val array = JSONArray()
        skills.forEach { skill ->
            val item = JSONObject()
            item.put("title", skill.title)
            item.put("prompt", skill.prompt)
            val checklist = JSONArray()
            skill.checklist.forEach { checklist.put(it) }
            item.put("checklist", checklist)
            val tags = JSONArray()
            skill.tags.forEach { tags.put(it) }
            item.put("tags", tags)
            array.put(item)
        }
        root.put("skills", array)
        return root.toString()
    }

    private fun sha256(text: String): String {
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            val bytes = digest.digest(text.toByteArray(Charsets.UTF_8))
            val builder = StringBuilder()
            for (index in 0 until bytes.size) builder.append(String.format(Locale.ROOT, "%02x", bytes[index]))
            builder.toString()
        } catch (error: Throwable) {
            text.hashCode().toString()
        }
    }

    private fun read(): List<Pack> {
        val raw = prefs.getString(KEY, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            val list = ArrayList<Pack>()
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val skills = ArrayList<Skill>()
                val skillsArray = item.optJSONArray("skills")
                if (skillsArray != null) {
                    for (position in 0 until skillsArray.length()) {
                        val skillObject = skillsArray.optJSONObject(position) ?: continue
                        skills.add(
                            Skill(
                                id = skillObject.optString("id"),
                                title = skillObject.optString("title"),
                                prompt = skillObject.optString("prompt"),
                                checklist = readStrings(skillObject.optJSONArray("checklist"), MAX_CHECKLIST),
                                tags = readStrings(skillObject.optJSONArray("tags"), MAX_TAGS)
                            )
                        )
                    }
                }
                list.add(
                    Pack(
                        id = item.optString("id"),
                        name = item.optString("name"),
                        version = item.optInt("version", 1),
                        sha256 = item.optString("sha256"),
                        installedAt = item.optLong("installedAt"),
                        active = item.optBoolean("active", true),
                        skills = skills
                    )
                )
            }
            list
        } catch (error: Throwable) {
            emptyList()
        }
    }

    private fun write(list: List<Pack>) {
        val array = JSONArray()
        list.forEach { pack ->
            val item = JSONObject()
            item.put("id", pack.id)
            item.put("name", pack.name)
            item.put("version", pack.version)
            item.put("sha256", pack.sha256)
            item.put("installedAt", pack.installedAt)
            item.put("active", pack.active)
            val skills = JSONArray()
            pack.skills.forEach { skill ->
                val skillObject = JSONObject()
                skillObject.put("id", skill.id)
                skillObject.put("title", skill.title)
                skillObject.put("prompt", skill.prompt)
                val checklist = JSONArray()
                skill.checklist.forEach { checklist.put(it) }
                skillObject.put("checklist", checklist)
                val tags = JSONArray()
                skill.tags.forEach { tags.put(it) }
                skillObject.put("tags", tags)
                skills.put(skillObject)
            }
            item.put("skills", skills)
            array.put(item)
        }
        prefs.edit().putString(KEY, array.toString()).apply()
    }

    companion object {
        private const val PREFS = "jarvis_cyberlab"
        private const val KEY = "skill_packs"
        private const val MAX_SKILLS = 40
        private const val MAX_PROMPT = 4000
        private const val MAX_CHECKLIST = 20
        private const val MAX_TAGS = 10
    }
}
