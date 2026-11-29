"""حماية المجموعة: قفل أنواع المحتوى (روابط، ملصقات، إلخ) — للمجموعات اللي تديرها."""
from telethon import events

import config
import database as db
from modules import help_entry, respond

TYPES = {
    "links": "روابط", "stickers": "ملصقات", "gifs": "متحركة", "photos": "صور",
    "videos": "فيديو", "voice": "صوتيات", "forwards": "توجيه",
}

help_entry("🛡 حماية", f"{config.PREFIX}lock نوع", "قفل نوع محتوى (links/stickers/gifs/photos/videos/voice/forwards)")
help_entry("🛡 حماية", f"{config.PREFIX}unlock نوع", "فك القفل")
help_entry("🛡 حماية", f"{config.PREFIX}locks", "عرض المقفول في هذي المجموعة")


def _key(chat_id):
    return f"locks:{chat_id}"


def register(client):
    @client.on(events.NewMessage(outgoing=True, pattern=config.cmd("lock")))
    async def lock(event):
        t = (event.pattern_match.group(1) or "").strip().lower()
        if t not in TYPES:
            await respond(event, "الأنواع: " + "، ".join(TYPES.keys()))
            return
        locks = set(db.get_setting(_key(event.chat_id), []))
        locks.add(t)
        db.set_setting(_key(event.chat_id), list(locks))
        await respond(event, f"🔒 انقفل: {TYPES[t]}")

    @client.on(events.NewMessage(outgoing=True, pattern=config.cmd("unlock")))
    async def unlock(event):
        t = (event.pattern_match.group(1) or "").strip().lower()
        locks = set(db.get_setting(_key(event.chat_id), []))
        locks.discard(t)
        db.set_setting(_key(event.chat_id), list(locks))
        await respond(event, f"🔓 انفك: {TYPES.get(t, t)}")

    @client.on(events.NewMessage(outgoing=True, pattern=config.cmd("locks", has_args=False)))
    async def locks(event):
        locks = db.get_setting(_key(event.chat_id), [])
        if not locks:
            await respond(event, "ماكو شي مقفول.")
            return
        await respond(event, "🛡 المقفول: " + "، ".join(TYPES.get(t, t) for t in locks))

    @client.on(events.NewMessage(incoming=True))
    async def guard(event):
        if event.is_private:
            return
        locks = db.get_setting(_key(event.chat_id), [])
        if not locks:
            return
        m = event.message
        hit = (
            ("links" in locks and (m.entities and any(e.__class__.__name__ in ("MessageEntityUrl", "MessageEntityTextUrl") for e in m.entities)))
            or ("stickers" in locks and m.sticker)
            or ("gifs" in locks and m.gif)
            or ("photos" in locks and m.photo)
            or ("videos" in locks and m.video)
            or ("voice" in locks and m.voice)
            or ("forwards" in locks and m.forward)
        )
        if hit:
            try:
                await m.delete()
            except Exception:  # noqa: BLE001
                pass
