package app.briefready.core

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Scope edits, documents and the agent calls, against a local fake server. */
class WorkspaceApiTest {
    private lateinit var server: MockWebServer
    private lateinit var api: BriefReadyApi

    private fun fixture(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()
    private fun json(code: Int, body: String) = MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)
    private fun body(r: okhttp3.mockwebserver.RecordedRequest) = Json.parseToJsonElement(r.body.readUtf8()) as JsonObject

    @Before fun setUp() {
        server = MockWebServer()
        server.start()
        api = BriefReadyApi(baseUrl = { server.url("/") }, token = { "signed.token" })
    }

    @After fun tearDown() = server.shutdown()

    @Test fun `changes a requirement's status with the server's wording`() = runTest {
        server.enqueue(json(200, fixture("project-synced.json")))
        api.updateRequirement("p1", "req-1", status = RequirementStatus.CONFIRMED)
        val r = server.takeRequest()
        assertEquals("POST", r.method)
        assertEquals("/api/mobile/projects/p1/requirements", r.path)
        val b = body(r)
        assertEquals("update", b["action"]!!.jsonPrimitive.content)
        assertEquals("confirmed", b["status"]!!.jsonPrimitive.content)
        assertNull(b["title"])
    }

    @Test fun `renames with PATCH and deletes with DELETE`() = runTest {
        server.enqueue(json(200, fixture("project-synced.json")))
        api.renameProject("p1", "  Bakery site ")
        server.takeRequest().let {
            assertEquals("PATCH", it.method)
            assertEquals("Bakery site", body(it)["name"]!!.jsonPrimitive.content)
        }
        server.enqueue(json(200, """{"ok":true}"""))
        api.deleteProject("p1")
        server.takeRequest().let {
            assertEquals("DELETE", it.method)
            assertEquals("/api/mobile/projects/p1", it.path)
        }
    }

    @Test fun `reads documents and tolerates a project without a proposal`() = runTest {
        server.enqueue(
            json(
                200,
                """{"brief":{"title":"Brief","markdown":"# Bakery"},"spec":{"title":"Spec","markdown":"# Spec"},"summary":{"title":"S","markdown":"x"},
                   "checklist":[{"id":"t1","title":"Set up hosting","priority":"high","completed":false,"order":1}],
                   "proposal":null,"history":[{"id":"h1","at":"2026-12-01T10:00:00.000Z","label":"Gift cards","action":"added","entity":"requirement","by":"You","detail":null,"extra":1}]}""",
            ),
        )
        val docs = api.documents("p1")
        assertEquals("# Bakery", docs.brief.markdown)
        assertEquals("Set up hosting", docs.checklist.single().title)
        assertNull(docs.proposal)
        assertEquals("You", docs.history.single().by)
    }

    @Test fun `asks the agent to check now and decides an approval`() = runTest {
        server.enqueue(
            json(
                200,
                """{"enabled":true,"sendMode":"dry_run","run":{"id":"r1","state":"waiting_on_client","status":"waiting_on_client","level":"L2","open":true},
                   "pauseMessage":null,"approvals":[{"id":"a1","kind":"send_email","status":"pending","title":"Send questions","detail":"3 questions",
                   "draft":{"subject":"Questions","body":"Hi","recipient":"c@example.com"}}],"policy":{}}""",
            ),
        )
        val overview = api.agent("p1", check = true)
        assertEquals("/api/agent/runs?projectId=p1&check=1", server.takeRequest().path)
        assertTrue(overview.enabled)
        assertEquals("L2", overview.run!!.level)
        assertEquals("Questions", overview.approvals.single().draft!!["subject"]!!.jsonPrimitive.content)

        server.enqueue(json(200, """{"approval":{"id":"a1"},"run":null}"""))
        api.decideApproval("a1", approve = false)
        server.takeRequest().let {
            assertEquals("/api/agent/approvals/a1", it.path)
            assertEquals("reject", body(it)["decision"]!!.jsonPrimitive.content)
        }
    }

    @Test fun `an agent that isn't switched on still parses`() = runTest {
        server.enqueue(json(200, """{"enabled":false,"sendMode":"dry_run","run":null,"approvals":[]}"""))
        val overview = api.agent("p1")
        assertFalse(overview.enabled)
        assertNull(overview.run)
    }

    @Test fun `ticks a task and turns a blocked approval into a readable error`() = runTest {
        server.enqueue(json(200, fixture("project-synced.json")))
        api.setTask("p1", "t1", true)
        server.takeRequest().let {
            assertEquals("/api/mobile/projects/p1/workspace", it.path)
            val b = body(it)
            assertEquals("checklist", b["action"]!!.jsonPrimitive.content)
            assertEquals("true", b["completed"]!!.jsonPrimitive.content)
        }
        server.enqueue(json(409, """{"error":"Set your hourly rate.","blockers":["Set your hourly rate."],"code":"NOT_READY"}"""))
        val e = runCatching { api.approveProposal("p1") }.exceptionOrNull() as ApiException
        assertEquals(ApiException.Kind.INVALID, e.kind)
        assertEquals("Set your hourly rate.", e.message)
    }

    @Test fun `reads an email draft and an assistant reply with its actions`() = runTest {
        server.enqueue(json(200, """{"draft":{"subject":"Questions","body":"Hi","recipient":"","template":"custom"}}"""))
        val draft = api.emailDraft("p1", "custom", "friendly", "normal")
        assertEquals("Questions", draft.subject)
        assertEquals("friendly", body(server.takeRequest())["tone"]!!.jsonPrimitive.content)

        server.enqueue(json(200, fixture("project-synced.json")))
        val project = api.project("p1")
        server.takeRequest()
        server.enqueue(json(200, """{"reply":"Two things are open.","suggestedFollowUps":["Draft the email"],"actions":[{"type":"record_decision","text":"Use Stripe"}]}"""))
        val reply = api.assistant(project, "What's open?", listOf(ChatTurn("user", "hi"), ChatTurn("assistant", "hello")))
        assertEquals("record_decision", reply.actions.single().type)
        val r = server.takeRequest()
        assertEquals("/api/assistant/chat", r.path)
        assertNull(r.getHeader("Authorization"))
        assertEquals(2, (body(r)["history"] as kotlinx.serialization.json.JsonArray).size)
    }

    @Test fun `sign-up without a token means the email must be confirmed`() = runTest {
        server.enqueue(json(200, """{"token":null,"user":{"id":"u1","email":"a@b.co","name":"A"}}"""))
        assertNull(api.signUp("A", "a@b.co", "longpassword1"))
        server.enqueue(json(200, """{"token":"t","user":{"id":"u1","email":"a@b.co","name":"A"}}""").setHeader("set-auth-token", "fresh.token"))
        assertEquals("fresh.token", api.signUp("A", "a@b.co", "longpassword1")!!.token)
        assertFalse(server.takeRequest().path!!.contains("sign-in"))
        assertTrue(server.takeRequest().path!!.endsWith("/sign-up/email"))
    }

    @Test fun `sends through Gmail with the sealed connection and confirmation`() = runTest {
        server.enqueue(json(200, """{"status":"sent","sentAt":"2026-12-13T10:00:00Z","session":"renewed"}"""))
        val sent = api.gmailSend("sealed", EmailDraft(subject = "Hi", body = "Body", recipient = "client@example.com"), "key-12345")
        val r = server.takeRequest()
        assertEquals("/api/mobile/gmail/send", r.path)
        assertEquals("sealed", r.getHeader("x-gmail-session"))
        assertEquals("Bearer signed.token", r.getHeader("Authorization"))
        val b = body(r)
        assertEquals("true", b["confirmedByUser"]!!.jsonPrimitive.content)
        assertEquals("key-12345", b["idempotencyKey"]!!.jsonPrimitive.content)
        assertEquals("renewed", sent.session)
    }

    @Test fun `a lost Gmail connection is not a sign-out`() = runTest {
        server.enqueue(json(401, """{"error":"Connect Gmail before sending.","code":"GMAIL_NOT_CONNECTED"}"""))
        val e = runCatching { api.gmailSend("old", EmailDraft(subject = "Hi", body = "B", recipient = "a@b.co"), "key-12345") }.exceptionOrNull() as ApiException
        assertEquals(ApiException.Kind.INVALID, e.kind)
        assertEquals(401, e.status)
        server.enqueue(json(401, """{"error":"Sign in"}"""))
        val signedOut = runCatching { api.gmailSend("old", EmailDraft(subject = "Hi", body = "B", recipient = "a@b.co"), "key-12345") }.exceptionOrNull() as ApiException
        assertEquals(ApiException.Kind.SIGNED_OUT, signedOut.kind)
    }

    @Test fun `asks for Gmail status with the connection the phone holds`() = runTest {
        server.enqueue(json(200, """{"enabled":true,"connected":true}"""))
        assertTrue(api.gmailStatus("sealed").connected)
        assertEquals("sealed", server.takeRequest().getHeader("x-gmail-session"))
        server.enqueue(json(200, """{"url":"https://accounts.google.com/o/oauth2/v2/auth?x=1"}"""))
        assertTrue(api.gmailConnectUrl().startsWith("https://accounts.google.com/"))
        assertEquals("POST", server.takeRequest().method)
    }
}
