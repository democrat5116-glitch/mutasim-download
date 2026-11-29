"""اختصارات نصية: تكتب اسم الاختصار فيتحوّل للنص الكامل."""
from telethon import events

import config
import database as db
from modules import help_entry, respond

help_entry("⌨️ اختصارات", f"{config.PREFIX}setshort اسم | النص", "إضافة اختصار")
help_entry("⌨️ اختصارات", f"{config.PREFIX}delshort اسم", "حذف اختصار")
help_entry("⌨️ اختصارات", f"{config.PREFIX}shorts", "عرض الاختصارات")
help_entry("⌨️ اختصارات", f"{config.PREFIX}s اسم", "إرسال نص الاختصار")


def register(client):
    @client.on(events.NewMessage(outgoing=True, pattern=config.cmd("setshort")))
    async def set_short(event):
        arg = event.pattern_match.group(1) or ""
        if "|" not in arg:
            await respond(event, f"الصيغة: `{config.PREFIX}setshort سلام | هلا بيك وحياك الله`")
            return
        name, text = arg.split("|", 1)
        name = name.strip()
        if not name:
            await respond(event, "اكتب اسم الاختصار.")
            return
        db.add_shortcut(name, text.strip())
        await respond(event, f"✅ انحفظ الاختصار «{name}». استعمله: `{config.PREFIX}s {name}`")

    @client.on(events.NewMessage(outgoing=True, pattern=config.cmd("delshort")))
    async def del_short(event):
        name = (event.pattern_match.group(1) or "").strip()
        ok = db.del_shortcut(name) if name else False
        await respond(event, "🗑️ انحذف." if ok else "ماكو اختصار بهذا الاسم.")

    @client.on(events.NewMessage(outgoing=True, pattern=config.cmd("shorts", has_args=False)))
    async def list_shorts(event):
        sc = db.shortcuts()
        if not sc:
            await respond(event, "ماكو اختصارات.")
            return
        await respond(event, "⌨️ **الاختصارات:**\n" + "\n".join(f"• `{k}` → {v[:40]}" for k, v in sc.items()))

    @client.on(events.NewMessage(outgoing=True, pattern=config.cmd("s")))
    async def use_short(event):
        name = (event.pattern_match.group(1) or "").strip()
        text = db.shortcuts().get(name)
        if text is None:
            await respond(event, "ماكو هيچي اختصار.")
            return
        await event.edit(text)
