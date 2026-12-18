import test from "node:test"
import assert from "node:assert/strict"
import { handle } from "./worker.mjs"

const env = { DEVICE_TOKEN: "a".repeat(40), OPENAI_API_KEY: "mock-server-only" }
function request(body, token = env.DEVICE_TOKEN) {
  const json = JSON.stringify(body)
  return new Request("https://example.org/ask", {
    method: "POST", body: json,
    headers: { authorization: "Bearer " + token, "content-type": "application/json",
      "content-length": String(new TextEncoder().encode(json).length) }
  })
}
test("rejects untrusted calls before forwarding", async () => {
  let calls = 0
  const fake = () => { calls++ }
  assert.equal((await handle(request({ question: "test" }, "wrong"), env, fake)).status, 401)
  assert.equal((await handle(request({ question: "x".repeat(4001) }), env, fake)).status, 400)
  assert.equal((await handle(request({ question: "test", model: "other" }), env, fake)).status, 400)
  assert.equal(calls, 0)
})
test("returns only the validated answer and explanation", async () => {
  const expected = { answer: "4", why: "Дві пари." }
  const res = await handle(request({ question: "2+2" }), env, async (url, init) => {
    assert.equal(url, "https://api.openai.com/v1/responses")
    assert.equal(init.headers.Authorization, "Bearer " + env.OPENAI_API_KEY)
    assert.equal(JSON.parse(init.body).input, "2+2")
    assert.equal(JSON.parse(init.body).store, false)
    return Response.json({ status: "completed", output: [{ content: [
      { type: "output_text", text: JSON.stringify(expected) }
    ] }] })
  })
  assert.equal(res.status, 200)
  assert.deepEqual(await res.json(), expected)
})
test("never echoes upstream error contents", async () => {
  const res = await handle(request({ question: "test" }), env, async () => new Response("private", { status: 429 }))
  assert.equal(res.status, 429)
  assert.equal((await res.text()).includes("private"), false)
})
