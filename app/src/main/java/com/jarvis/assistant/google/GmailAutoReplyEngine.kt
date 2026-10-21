package com.jarvis.assistant.google

import android.content.Context
import android.util.Base64
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.network.HttpChatClient
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * One Gmail auto-reply cycle: list fresh inbox messages, skip newsletters,
 * robots and already-answered threads, then reply with the connected chat
 * endpoint (AI) or a polite template fallback.
 */
object GmailAutoReplyEngine {

    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private const val GMAIL_BASE = "https://gmail.googleapis.com/gmail/v1/users/me"
    private const val MAX_REPLIES_PER_CYCLE = 3

    private val ROBOT_SENDERS = listOf(
        "no-reply", "noreply", "no_reply", "donotreply", "do-not-reply", "mailer-daemon",
        "postmaster", "newsletter", "news@", "notifications@", "notification@",
        "marketing", "promo", "automated", "bounce", "digest"
    )

    private data class Mail(
        val id: String,
        val threadId: String,
        val fromName: String,
        val fromAddress: String,
        val toHeader: String,
        val subject: String,
        val messageId: String,
        val snippet: String
    )

    /** Runs one auto-reply cycle and returns a short human-readable summary. */
    fun runCycle(context: Context, token: String): String {
        val prefs = GmailAutoReplyPrefs(context)
        val me = GoogleWorkspaceManager.preferences(context).accountEmail.lowercase()
        val now = System.currentTimeMillis()
        val cutoffSec = when {
            prefs.lastCheckMs <= 0L -> (now - TimeUnit.HOURS.toMillis(2)) / 1000L
            now - prefs.lastCheckMs > TimeUnit.DAYS.toMillis(1) -> (now - TimeUnit.DAYS.toMillis(1)) / 1000L
            else -> prefs.lastCheckMs / 1000L
        }
        val mails = ArrayList<Mail>()
        try {
            val listUrl = GMAIL_BASE + "/messages?maxResults=25&q=" +
                android.net.Uri.encode("in:inbox after:" + cutoffSec)
            val listBody = http.newCall(
                Request.Builder().url(listUrl).header("Authorization", "Bearer " + token).build()
            ).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("Gmail list failed: HTTP " + resp.code)
                JSONObject(resp.body?.string() ?: "{}")
            }
            val ids = listBody.optJSONArray("messages") ?: JSONArray()
            for (i in 0 until ids.length()) {
                val id = ids.optJSONObject(i)?.optString("id").orEmpty()
                if (id.isBlank()) continue
                fetchMail(token, id)?.let { mails.add(it) }
            }
        } catch (e: Exception) {
            return "Gmail check failed: " + (e.message ?: "unknown error")
        }

        var replied = 0
        var skipped = 0
        for (mail in mails) {
            val threadKey = if (mail.threadId.isBlank()) mail.id else mail.threadId
            val fromAddr = mail.fromAddress.lowercase()
            val toLower = mail.toHeader.lowercase()
            if (fromAddr.isBlank() || fromAddr == me ||
                ROBOT_SENDERS.any { fromAddr.contains(it) } ||
                prefs.hasReplied(threadKey) ||
                (toLower.isNotBlank() && me.isNotBlank() && !toLower.contains(me))
            ) {
                skipped++
                continue
            }
            if (replied >= MAX_REPLIES_PER_CYCLE) break
            val subject = if (mail.subject.startsWith("Re:", true)) mail.subject else "Re: " + mail.subject
            val body = composeReply(context, mail, me)
            if (sendReply(token, mail, subject, body)) {
                prefs.markReplied(threadKey)
                prefs.repliedCount = prefs.repliedCount + 1
                replied++
            }
        }
        prefs.lastCheckMs = now
        val summary = "Checked " + mails.size + " inbox messages - replied " + replied + ", skipped " + skipped +
            ". Total replies sent: " + prefs.repliedCount + "."
        prefs.lastSummary = summary
        return summary
    }

    private fun fetchMail(token: String, id: String): Mail? {
        return try {
            val url = GMAIL_BASE + "/messages/" + id +
                "?format=metadata&metadataHeaders=From&metadataHeaders=To&metadataHeaders=Subject&metadataHeaders=Message-ID"
            val json = http.newCall(
                Request.Builder().url(url).header("Authorization", "Bearer " + token).build()
            ).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("HTTP " + resp.code)
                JSONObject(resp.body?.string() ?: "{}")
            }
            val headers = json.optJSONObject("payload")?.optJSONArray("headers") ?: JSONArray()
            fun header(name: String): String {
                for (i in 0 until headers.length()) {
                    val h = headers.optJSONObject(i) ?: continue
                    if (h.optString("name").equals(name, ignoreCase = true)) return h.optString("value").trim()
                }
                return ""
            }
            val from = header("From")
            val match = Regex("<([^>]+)>").find(from)
            val address = match?.groupValues?.get(1) ?: from.substringBefore("<").trim()
            val name = if (match != null) from.substringBefore("<").trim().trim('"') else from.substringBefore("@")
            Mail(
                id = id,
                threadId = json.optString("threadId"),
                fromName = name,
                fromAddress = address,
                toHeader = header("To"),
                subject = header("Subject").ifBlank { "(no subject)" },
                messageId = header("Message-ID"),
                snippet = json.optString("snippet").take(600)
            )
        } catch (e: Exception) {
            null
        }
    }

    private fun composeReply(context: Context, mail: Mail, me: String): String {
        val preferences = JarvisApp.instance.preferences
        val endpoint = preferences.customEndpoint
        if (endpoint.isNotBlank()) {
            try {
                val prompt = "You are Jarvis, the personal AI assistant of " + me + ". " +
                    "Write a short, warm, professional reply to the email below. Use the same language as the email. " +
                    "2 to 4 sentences maximum. Plain text only, no subject line, no invented facts, dates or promises. " +
                    "Output only the reply body.\n\nFrom: " + mail.fromName + " <" + mail.fromAddress + ">\n" +
                    "Subject: " + mail.subject + "\nEmail: " + mail.snippet
                val ai = runBlocking {
                    withTimeoutOrNull(45_000L) {
                        HttpChatClient().ask(endpoint, prompt, preferences.apiKey, preferences.customChatModel)
                    }
                }?.trim()
                if (!ai.isNullOrBlank() && ai.length <= 4000) {
                    return ai.replace("\r", "")
                }
            } catch (_: Exception) {
            }
        }
        val greeting = if (mail.fromName.isNotBlank()) "Hello " + mail.fromName + "," else "Hello,"
        return greeting + "\n\nThank you for your email regarding " + mail.subject +
            ". I have received your message and will get back to you shortly.\n\nBest regards"
    }

    private fun sendReply(token: String, mail: Mail, subject: String, body: String): Boolean {
        return try {
            val mime = StringBuilder()
            mime.append("To: ").append(mail.fromAddress).append("\r\n")
            mime.append("Subject: ").append(subject).append("\r\n")
            if (mail.messageId.isNotBlank()) {
                mime.append("In-Reply-To: ").append(mail.messageId).append("\r\n")
                mime.append("References: ").append(mail.messageId).append("\r\n")
            }
            mime.append("Content-Type: text/plain; charset=\"UTF-8\"\r\n\r\n")
            mime.append(body)
            val raw = Base64.encodeToString(
                mime.toString().toByteArray(Charsets.UTF_8),
                Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
            )
            val payload = JSONObject().put("raw", raw)
            if (mail.threadId.isNotBlank()) payload.put("threadId", mail.threadId)
            val request = Request.Builder()
                .url(GMAIL_BASE + "/messages/send")
                .header("Authorization", "Bearer " + token)
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .build()
            http.newCall(request).execute().use { resp -> resp.isSuccessful }
        } catch (e: Exception) {
            false
        }
    }
}
