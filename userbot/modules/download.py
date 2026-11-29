"""تنزيل من المنصات (يوتيوب، تيك توك، انستغرام…) عبر yt-dlp."""
import os
import glob

from telethon import events

import config
from modules import help_entry

help_entry("📥 تنزيل", f"{config.PREFIX}dl رابط", "تنزيل فيديو/صوت من رابط وإرساله")
help_entry("📥 تنزيل", f"{config.PREFIX}mp3 رابط", "تنزيل الصوت فقط (mp3)")


async def _download(event, audio_only: bool):
    url = (event.pattern_match.group(1) or "").strip()
    if not url:
        await event.edit("اكتب الرابط بعد الأمر.")
        return
    try:
        import yt_dlp  # noqa: F401
    except ImportError:
        await event.edit("ثبّت المتطلبات أول: `pip install yt-dlp`")
        return

    os.makedirs(config.DOWNLOAD_DIR, exist_ok=True)
    await event.edit("📥 جاري التنزيل…")
    out = os.path.join(config.DOWNLOAD_DIR, "%(id)s.%(ext)s")
    opts = {
        "outtmpl": out,
        "quiet": True,
        "noplaylist": True,
        "max_filesize": 2 * 1024 * 1024 * 1024,  # 2GB حد تيليجرام
    }
    if audio_only:
        opts["format"] = "bestaudio/best"
        opts["postprocessors"] = [{"key": "FFmpegExtractAudio", "preferredcodec": "mp3"}]
    else:
        opts["format"] = "mp4/bestvideo+bestaudio/best"

    import yt_dlp
    try:
        with yt_dlp.YoutubeDL(opts) as ydl:
            info = ydl.extract_info(url, download=True)
        vid = info["id"]
        files = glob.glob(os.path.join(config.DOWNLOAD_DIR, f"{vid}.*"))
        if not files:
            await event.edit("❌ ما انحصل ملف (ربما أكبر من الحد).")
            return
        path = files[0]
        await event.edit("📤 جاري الرفع…")
        await event.client.send_file(
            event.chat_id, path,
            caption=info.get("title", "")[:1000],
            reply_to=event.reply_to_msg_id,
        )
        await event.delete()
    except Exception as e:  # noqa: BLE001
        await event.edit(f"❌ فشل التنزيل: {e}")
    finally:
        for f in glob.glob(os.path.join(config.DOWNLOAD_DIR, "*")):
            try:
                os.remove(f)
            except OSError:
                pass


def register(client):
    @client.on(events.NewMessage(outgoing=True, pattern=config.cmd("dl")))
    async def dl(event):
        await _download(event, audio_only=False)

    @client.on(events.NewMessage(outgoing=True, pattern=config.cmd("mp3")))
    async def mp3(event):
        await _download(event, audio_only=True)
