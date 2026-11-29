"""أوامر وقتية: تغيير الاسم/البايو تلقائياً، مع دعم عرض الوقت."""
import asyncio
from datetime import datetime

try:
    from zoneinfo import ZoneInfo
    BAGHDAD = ZoneInfo("Asia/Baghdad")
except Exception:  # noqa: BLE001
    BAGHDAD = None

from telethon import events
from telethon.tl.functions.account import UpdateProfileRequest

import config
import database as db
from modules import help_entry, respond

help_entry("⏱ وقتية", f"{config.PREFIX}autobio نص", "بايو متغيّر (استعمل {time} للوقت) — فعّل بـ on")
help_entry("⏱ وقتية", f"{config.PREFIX}autoname نص", "اسم متغيّر (استعمل {time} للوقت)")
help_entry("⏱ وقتية", f"{config.PREFIX}autobio on|off", "تشغيل/إيقاف البايو المتغيّر")
help_entry("⏱ وقتية", f"{config.PREFIX}autoname on|off", "تشغيل/إيقاف الاسم المتغيّر")

MIN_INTERVAL = 60  # ثانية — حتى ما يصير flood


def _now():
    t = datetime.now(BAGHDAD) if BAGHDAD else datetime.now()
    return t.strftime("%H:%M")


def register(client):
    async def _set(event, key, label):
        arg = (event.pattern_match.group(1) or "").strip()
        if arg.lower() in ("on", "off", "تشغيل", "ايقاف", "إيقاف"):
            on = arg.lower() in ("on", "تشغيل")
            db.set_setting(key + "_on", on)
            await respond(event, f"{label}: {'مفعّل ✅' if on else 'متوقف ⏹'}")
            return
        if not arg:
            await respond(event, f"اكتب النص. مثال: `{config.PREFIX}autobio عالساعة {{time}} 🕐`")
            return
        db.set_setting(key + "_text", arg)
        db.set_setting(key + "_on", True)
        await respond(event, f"✅ انحفظ {label} وتفعّل. يتحدّث كل دقيقة.")

    @client.on(events.NewMessage(outgoing=True, pattern=config.cmd("autobio")))
    async def autobio(event):
        await _set(event, "autobio", "البايو المتغيّر")

    @client.on(events.NewMessage(outgoing=True, pattern=config.cmd("autoname")))
    async def autoname(event):
        await _set(event, "autoname", "الاسم المتغيّر")


async def start_background(client):
    async def loop():
        while True:
            try:
                if db.get_setting("autobio_on", False):
                    txt = (db.get_setting("autobio_text", "") or "").replace("{time}", _now())
                    if txt:
                        await client(UpdateProfileRequest(about=txt[:70]))
                if db.get_setting("autoname_on", False):
                    txt = (db.get_setting("autoname_text", "") or "").replace("{time}", _now())
                    if txt:
                        await client(UpdateProfileRequest(first_name=txt[:64]))
            except Exception:  # noqa: BLE001
                pass
            await asyncio.sleep(MIN_INTERVAL)

    asyncio.create_task(loop())
