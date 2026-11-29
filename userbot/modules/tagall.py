"""منشن جماعي لأعضاء المجموعة (أداة إدارة للمجموعات اللي تديرها)."""
import asyncio

from telethon import events
from telethon.tl.types import User

import config
from modules import help_entry, respond

help_entry("👥 مجموعات", f"{config.PREFIX}tagall نص", "منشن أعضاء المجموعة (بحد أقصى معقول)")

MAX_MENTIONS = 100   # حد حتى ما يصير إزعاج/حظر
PER_MESSAGE = 5


def register(client):
    @client.on(events.NewMessage(outgoing=True, pattern=config.cmd("tagall")))
    async def tagall(event):
        if event.is_private:
            await respond(event, "هذا الأمر للمجموعات بس.")
            return
        note = (event.pattern_match.group(1) or "📢").strip()
        await event.delete()
        mentions, count = [], 0
        async for user in event.client.iter_participants(event.chat_id, limit=MAX_MENTIONS):
            if isinstance(user, User) and not user.bot and not user.deleted:
                name = user.first_name or "عضو"
                mentions.append(f"[{name}](tg://user?id={user.id})")
                count += 1
                if len(mentions) >= PER_MESSAGE:
                    await event.client.send_message(event.chat_id, f"{note}\n" + " ، ".join(mentions))
                    mentions = []
                    await asyncio.sleep(1.5)
        if mentions:
            await event.client.send_message(event.chat_id, f"{note}\n" + " ، ".join(mentions))
