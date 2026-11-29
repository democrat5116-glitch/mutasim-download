"""النسخ التلقائي من قناة/مجموعة إلى أخرى (تملكها أنت)."""
from telethon import events

import config
import database as db
from modules import help_entry, respond


def _ownership_note():
    return "⚠️ استعمل النسخ فقط بين قنوات تملكها أو مسموح لك بالنقل منها."


help_entry("🔄 نسخ", f"{config.PREFIX}addroute مصدر وجهة", "نسخ أي منشور جديد من المصدر إلى الوجهة")
help_entry("🔄 نسخ", f"{config.PREFIX}delroute مصدر وجهة", "حذف مسار نسخ")
help_entry("🔄 نسخ", f"{config.PREFIX}routes", "عرض مسارات النسخ")


def register(client):
    @client.on(events.NewMessage(outgoing=True, pattern=config.cmd("addroute")))
    async def add_route(event):
        parts = (event.pattern_match.group(1) or "").split()
        if len(parts) != 2:
            await respond(event, f"الصيغة: `{config.PREFIX}addroute <معرّف_المصدر> <معرّف_الوجهة>`")
            return
        try:
            src, dst = int(parts[0]), int(parts[1])
        except ValueError:
            await respond(event, "المعرّفات لازم تكون أرقام.")
            return
        db.add_route(src, dst)
        await respond(event, f"✅ تم. أي منشور جديد بـ `{src}` راح ينتقل لـ `{dst}`.\n{_ownership_note()}")

    @client.on(events.NewMessage(outgoing=True, pattern=config.cmd("delroute")))
    async def del_route(event):
        parts = (event.pattern_match.group(1) or "").split()
        if len(parts) != 2:
            await respond(event, "اكتب المصدر والوجهة.")
            return
        try:
            ok = db.del_route(int(parts[0]), int(parts[1]))
        except ValueError:
            ok = False
        await respond(event, "🗑️ انحذف المسار." if ok else "ماكو هيچي مسار.")

    @client.on(events.NewMessage(outgoing=True, pattern=config.cmd("routes", has_args=False)))
    async def routes(event):
        rs = db.all_routes()
        if not rs:
            await respond(event, "ماكو مسارات نسخ.")
            return
        await respond(event, "🔄 **المسارات:**\n" + "\n".join(f"• `{r['src']}` → `{r['dst']}`" for r in rs))

    @client.on(events.NewMessage())
    async def mirror(event):
        dsts = db.routes_for(event.chat_id)
        for dst in dsts:
            try:
                await event.client.forward_messages(dst, event.message)
            except Exception:  # noqa: BLE001
                try:
                    await event.client.send_message(dst, event.message)
                except Exception:  # noqa: BLE001
                    pass
