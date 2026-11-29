"""رسائل ترحيب الأعضاء الجدد في المجموعات."""
from telethon import events

import config
import database as db
from modules import help_entry, respond

help_entry("👋 ترحيب", f"{config.PREFIX}setwelcome نص", "تعيين ترحيب للمجموعة ({name} = اسم العضو)")
help_entry("👋 ترحيب", f"{config.PREFIX}delwelcome", "إلغاء الترحيب في المجموعة")


def register(client):
    @client.on(events.NewMessage(outgoing=True, pattern=config.cmd("setwelcome")))
    async def set_welcome(event):
        if event.is_private:
            await respond(event, "هذا الأمر للمجموعات.")
            return
        text = (event.pattern_match.group(1) or "").strip()
        if not text:
            await respond(event, "اكتب نص الترحيب. تقدر تستعمل `{name}` لاسم العضو.")
            return
        db.set_welcome(event.chat_id, text)
        await respond(event, "✅ انحفظ الترحيب لهذي المجموعة.")

    @client.on(events.NewMessage(outgoing=True, pattern=config.cmd("delwelcome", has_args=False)))
    async def del_welcome(event):
        ok = db.del_welcome(event.chat_id)
        await respond(event, "🗑️ انلغى الترحيب." if ok else "ماكو ترحيب أصلاً.")

    @client.on(events.ChatAction)
    async def greet(event):
        if not event.user_added and not event.user_joined:
            return
        text = db.get_welcome(event.chat_id)
        if not text:
            return
        try:
            user = await event.get_user()
            name = user.first_name if user else "عضو"
            mention = f"[{name}](tg://user?id={user.id})" if user else name
            await event.reply(text.replace("{name}", mention))
        except Exception:  # noqa: BLE001
            pass
