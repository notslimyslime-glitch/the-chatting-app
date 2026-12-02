export async function onRequestGet({ env }) {
  try {
    const result = await env.DB.prepare("SELECT 1 AS ok").first();

    return Response.json({
      ok: result?.ok === 1,
      service: "chit-chat-api",
      database: "connected"
    });
  } catch (error) {
    return Response.json(
      { ok: false, error: "Database connection failed" },
      { status: 503 }
    );
  }
}
