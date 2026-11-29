"""الردود التلقائية (فلاتر كلمات)."""
from telethon import events

import config
import database as db
from modules import help_entry, respond

help_entry("💬 ردود", f"{config.PREFIX}setreply الكلمة | الرد", "إضافة رد تلقائي (تطابق كامل)")
help_entry("💬 ردود", f"{config.PREFIX}setreplyin الكلمة | الرد", "رد عند احتواء الرسالة للكلمة")
help_entry("💬 ردود", f"{config.PREFIX}delreply الكلمة", "حذف رد")
help_entry("💬 ردود", f"{config.PREFIX}replies", "عرض كل الردود")


def register(client):
    @client.on(events.NewMessage(outgoing=True, pattern=config.cmd("setreply")))
    async def set_reply(event):
        await _add(event, "exact")

    @client.on(events.NewMessage(outgoing=True, pattern=config.cmd("setreplyin")))
    async def set_reply_in(event):
        await _add(event, "contains")

    async def _add(event, mode):
        arg = (event.pattern_match.group(1) or "")
        if "|" not in arg:
            await respond(event, f"الصيغة: `{config.PREFIX}setreply الكلمة | الرد`")
            return
        trig, reply = arg.split("|", 1)
        if not trig.strip():
            await respond(event, "اكتب الكلمة قبل |")
            return
        db.add_filter(trig, reply.strip(), mode)
        await respond(event, f"✅ انحفظ الرد على «{trig.strip()}».")

    @client.on(events.NewMessage(outgoing=True, pattern=config.cmd("delreply")))
    async def del_reply(event):
        arg = (event.pattern_match.group(1) or "").strip()
        ok = db.del_filter(arg) if arg else False
        await respond(event, "🗑️ انحذف." if ok else "ماكو رد بهذا الاسم.")

    @client.on(events.NewMessage(outgoing=True, pattern=config.cmd("replies", has_args=False)))
    async def list_replies(event):
        fs = db.list_filters()
        if not fs:
            await respond(event, "ماكو ردود محفوظة.")
            return
        lines = [f"• `{f['trigger']}` ({'احتواء' if f['mode'] == 'contains' else 'تطابق'}) → {f['reply'][:40]}" for f in fs]
        await respond(event, "💬 **الردود:**\n" + "\n".join(lines))

    @client.on(events.NewMessage(incoming=True))
    async def responder(event):
        text = (event.raw_text or "").strip().lower()
        if not text:
            return
        for f in db.list_filters():
            if f["mode"] == "exact" and text == f["trigger"]:
                await event.reply(f["reply"]); return
            if f["mode"] == "contains" and f["trigger"] in text:
                await event.reply(f["reply"]); return
