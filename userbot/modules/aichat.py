"""رد الذكاء الاصطناعي بالخاص + أمر سؤال سريع."""
from telethon import events

import config
import database as db
import llm
from modules import help_entry, respond

help_entry("🤖 ذكاء", f"{config.PREFIX}ai on|off", "تشغيل/إيقاف الرد الآلي بالخاص")
help_entry("🤖 ذكاء", f"{config.PREFIX}ask سؤال", "اسأل الذكاء الاصطناعي")


def register(client):
    @client.on(events.NewMessage(outgoing=True, pattern=config.cmd("ai")))
    async def ai_toggle(event):
        arg = (event.pattern_match.group(1) or "").strip().lower()
        if arg in ("on", "تشغيل"):
            db.set_setting("ai_private", True)
            await respond(event, "🤖 الرد الآلي بالخاص: **مفعّل**")
        elif arg in ("off", "ايقاف", "إيقاف"):
            db.set_setting("ai_private", False)
            await respond(event, "🤖 الرد الآلي بالخاص: **متوقف**")
        else:
            state = "مفعّل" if db.get_setting("ai_private", False) else "متوقف"
            await respond(event, f"الحالة: **{state}**\nاستعمل: `{config.PREFIX}ai on` أو `{config.PREFIX}ai off`")

    @client.on(events.NewMessage(outgoing=True, pattern=config.cmd("ask")))
    async def ask(event):
        q = (event.pattern_match.group(1) or "").strip()
        if not q and event.is_reply:
            r = await event.get_reply_message()
            q = r.raw_text if r else ""
        if not q:
            await respond(event, f"اكتب سؤالك: `{config.PREFIX}ask ...`")
            return
        await event.edit("🤔 ...")
        try:
            ans = await llm.ask(q, system="أجب بإيجاز ووضوح باللهجة العراقية.")
            await event.edit(ans[:4000])
        except Exception as e:  # noqa: BLE001
            await event.edit(f"❌ تعذّر الرد: {e}")

    @client.on(events.NewMessage(incoming=True, func=lambda e: e.is_private))
    async def auto_private(event):
        if not db.get_setting("ai_private", False):
            return
        if event.raw_text and event.raw_text.startswith(config.PREFIX):
            return
        try:
            async with event.client.action(event.chat_id, "typing"):
                ans = await llm.ask(event.raw_text or "", system=config.AI_PERSONA, max_tokens=300)
            await event.reply(ans[:2000])
        except Exception:  # noqa: BLE001
            pass
