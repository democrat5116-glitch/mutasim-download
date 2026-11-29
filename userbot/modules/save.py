"""حفظ الوسائط إلى «المحفوظات» أو مجموعة تخزين تختارها."""
from telethon import events

import config
import database as db
from modules import help_entry, respond

help_entry("🗂 حفظ", f"{config.PREFIX}save", "حفظ الرسالة/الوسائط المُرد عليها (بالرد)")
help_entry("🗂 حفظ", f"{config.PREFIX}setstore معرّف", "تعيين مجموعة تخزين (الافتراضي: المحفوظات)")


def register(client):
    @client.on(events.NewMessage(outgoing=True, pattern=config.cmd("setstore")))
    async def set_store(event):
        arg = (event.pattern_match.group(1) or "").strip()
        if not arg:
            db.set_setting("store_chat", None)
            await respond(event, "📥 رجع التخزين للمحفوظات.")
            return
        try:
            db.set_setting("store_chat", int(arg))
            await respond(event, f"✅ مجموعة التخزين: `{arg}`")
        except ValueError:
            await respond(event, "اكتب معرّف رقمي صحيح.")

    @client.on(events.NewMessage(outgoing=True, pattern=config.cmd("save", has_args=False)))
    async def save(event):
        if not event.is_reply:
            await respond(event, "رد على الرسالة اللي تريد تحفظها بـ `.save`")
            return
        msg = await event.get_reply_message()
        target = db.get_setting("store_chat") or "me"
        try:
            await msg.forward_to(target)
            await respond(event, "✅ انحفظت.")
        except Exception as e:  # noqa: BLE001
            await respond(event, f"❌ ما انحفظت: {e}")
