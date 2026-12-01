"""
نقطة التشغيل الرئيسية لليوزربوت النظيف.
- يتصل بالحساب عن طريق StringSession (مو ملف جلسة مرفوع).
- يحمّل كل الوحدات (modules) ويسجّل أوامرها.
- ماكو أي اتصال خفي بأي جهة خارجية غير تيليجرام ومزوّد الذكاء الاصطناعي اللي تختاره.
"""
import asyncio
import logging

from telethon import TelegramClient
from telethon.sessions import StringSession

import config
from modules import admin, aichat, autoreply, copy, download, groupguard, save, shield, shortcuts, tagall, timed, translate, welcome

logging.basicConfig(level=logging.INFO, format="%(asctime)s | %(levelname)s | %(message)s")
log = logging.getLogger("userbot")

MODULES = [admin, autoreply, aichat, shortcuts, download, save, copy, tagall, translate, timed, welcome, groupguard, shield]


async def main():
    missing = config.ensure_config()
    if missing:
        log.error("ناقص إعدادات: %s — راجع README.md", ", ".join(missing))
        return

    client = TelegramClient(StringSession(config.SESSION), config.API_ID, config.API_HASH)
    await client.start()
    me = await client.get_me()
    if not config.OWNER_ID:
        config.OWNER_ID = me.id

    for m in MODULES:
        try:
            m.register(client)
        except Exception:  # noqa: BLE001
            log.exception("فشل تحميل الوحدة %s", m.__name__)

    # مهام الخلفية (تغيير الاسم/البايو تلقائياً + مراقب الدرع)
    await timed.start_background(client)
    await shield.start_background(client)

    log.info("✅ اليوزربوت شغّال على حساب: %s (%s)", me.first_name, me.id)
    log.info("اكتب %shelp بأي محادثة حتى تشوف الأوامر.", config.PREFIX)
    await client.run_until_disconnected()


if __name__ == "__main__":
    asyncio.run(main())
