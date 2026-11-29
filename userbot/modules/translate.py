"""ترجمة الرسائل عبر الذكاء الاصطناعي."""
from telethon import events

import config
import llm
from modules import help_entry, respond

help_entry("🌍 ترجمة", f"{config.PREFIX}tr لغة", "ترجمة الرسالة المُرد عليها (مثال: .tr en)")

LANGS = {
    "ar": "العربية", "en": "الإنجليزية", "tr": "التركية", "fa": "الفارسية",
    "ku": "الكردية", "fr": "الفرنسية", "de": "الألمانية", "es": "الإسبانية", "ru": "الروسية",
}


def register(client):
    @client.on(events.NewMessage(outgoing=True, pattern=config.cmd("tr")))
    async def translate(event):
        arg = (event.pattern_match.group(1) or "en").strip().lower()
        target = LANGS.get(arg, arg)
        text = ""
        if event.is_reply:
            r = await event.get_reply_message()
            text = r.raw_text if r else ""
        else:
            text = arg  # لو ماكو رد، يترجم النص نفسه للإنجليزية
            target = LANGS["en"]
        if not text:
            await respond(event, f"رد على رسالة بـ `{config.PREFIX}tr en`")
            return
        await event.edit("🌍 ...")
        try:
            out = await llm.ask(
                f"ترجم النص التالي إلى {target} فقط، بدون أي شرح:\n\n{text}",
                temperature=0.2,
            )
            await event.edit(f"🌍 **{target}:**\n{out[:3500]}")
        except Exception as e:  # noqa: BLE001
            await event.edit(f"❌ تعذّرت الترجمة: {e}")
