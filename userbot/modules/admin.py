"""أوامر أساسية: فحص، معلومات، قائمة المساعدة، إعادة تشغيل."""
import os
import sys
import time

from telethon import events

import config
from modules import COMMANDS, help_entry, respond

_START = time.time()

help_entry("⚙️ عام", f"{config.PREFIX}ping", "فحص سرعة الاستجابة")
help_entry("⚙️ عام", f"{config.PREFIX}alive", "حالة البوت ومدة التشغيل")
help_entry("⚙️ عام", f"{config.PREFIX}id", "معرّف المحادثة أو الرسالة المُرد عليها")
help_entry("⚙️ عام", f"{config.PREFIX}help", "عرض كل الأوامر")
help_entry("⚙️ عام", f"{config.PREFIX}restart", "إعادة تشغيل البوت")


def register(client):
    @client.on(events.NewMessage(outgoing=True, pattern=config.cmd("ping", has_args=False)))
    async def ping(event):
        t = time.time()
        await event.edit("🏓 ...")
        await event.edit(f"🏓 **Pong!** `{(time.time() - t) * 1000:.0f} ms`")

    @client.on(events.NewMessage(outgoing=True, pattern=config.cmd("alive", has_args=False)))
    async def alive(event):
        up = int(time.time() - _START)
        h, m, s = up // 3600, (up % 3600) // 60, up % 60
        await respond(
            event,
            "✨ **اليوزربوت شغّال**\n"
            f"⏱ مدة التشغيل: `{h}س {m}د {s}ث`\n"
            f"🔧 البادئة: `{config.PREFIX}`\n"
            f"ℹ️ اكتب `{config.PREFIX}help` لكل الأوامر.",
        )

    @client.on(events.NewMessage(outgoing=True, pattern=config.cmd("id", has_args=False)))
    async def get_id(event):
        lines = [f"💬 محادثة: `{event.chat_id}`"]
        if event.is_reply:
            r = await event.get_reply_message()
            if r and r.sender_id:
                lines.append(f"👤 المُرسِل: `{r.sender_id}`")
        await respond(event, "\n".join(lines))

    @client.on(events.NewMessage(outgoing=True, pattern=config.cmd("help")))
    async def help_cmd(event):
        arg = (event.pattern_match.group(1) or "").strip()
        if arg:
            # بحث عن أمر محدّد
            hits = []
            for section, items in COMMANDS.items():
                for c, d in items:
                    if arg in c:
                        hits.append(f"`{c}` — {d}")
            await respond(event, "\n".join(hits) if hits else "ماكو أمر بهذا الاسم.")
            return
        out = ["🤖 **أوامر اليوزربوت**\n"]
        for section, items in COMMANDS.items():
            out.append(f"**{section}**")
            for c, d in items:
                out.append(f"• `{c}` — {d}")
            out.append("")
        await respond(event, "\n".join(out))

    @client.on(events.NewMessage(outgoing=True, pattern=config.cmd("restart", has_args=False)))
    async def restart(event):
        await event.edit("♻️ جاري إعادة التشغيل…")
        os.execv(sys.executable, [sys.executable, "userbot.py"])
