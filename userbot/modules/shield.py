"""
🛡 الدرع الدفاعي (Anti-Nuke) — حماية مجموعاتك من هجمات "التطيير".

الفلسفة (مثل الأمن السيبراني): ما نهاجم أحد — ندرس الهجمة ونصدّها.
كل الحماية تشتغل فقط ضمن صلاحياتك كأدمن. ماكو شي يعطيك قوة فوق صلاحيات تيليجرام.

يصدّ:
  • الفيضان (Flood): رش رسائل بسرعة → كتم تلقائي.
  • الهجوم الجماعي (Raid): دخول مفاجئ لأعضاء كثيرين → تقييد الداخلين مؤقتاً + تنبيه.
  • طرد/حظر/حذف من أدمن أو بوت غير موثوق → تنبيه + إرجاع المطرود (إذا عدنا صلاحية).
  • ترقية خبيثة لأدمن/بوت غريب → تنبيه + تنزيله (إذا إنت المالك).

ما يقدر يسوي (نكون صادقين):
  • ما يمنع البلاغات الجماعية على حسابك — تيليجرام هو اللي يقرر الحظر، مو أي كود.
  • ما يشتغل إلا إذا اليوزربوت أدمن بالمجموعة وعنده الصلاحيات المناسبة.
"""
import time
from collections import defaultdict, deque

from telethon import events
from telethon.tl.functions.channels import EditAdminRequest, EditBannedRequest, GetAdminLogRequest
from telethon.tl.types import (
    ChannelAdminLogEventsFilter,
    ChannelParticipantAdmin,
    ChannelParticipantBanned,
    ChatAdminRights,
    ChatBannedRights,
)

import config
import database as db
from modules import help_entry, respond

help_entry("🛡 الدرع", f"{config.PREFIX}guard on|off", "تشغيل/إيقاف الدرع بهذي المجموعة")
help_entry("🛡 الدرع", f"{config.PREFIX}guard status", "حالة الدرع والإعدادات")
help_entry("🛡 الدرع", f"{config.PREFIX}trust", "اعتبار عضو موثوق (بالرد عليه) — ما ينراقب")
help_entry("🛡 الدرع", f"{config.PREFIX}untrust", "إلغاء التوثيق (بالرد)")
help_entry("🛡 الدرع", f"{config.PREFIX}trusted", "عرض الموثوقين")

# إعدادات افتراضية
FLOOD_MSGS = 8          # عدد الرسائل
FLOOD_WINDOW = 6        # خلال كم ثانية
FLOOD_MUTE = 1800       # مدة الكتم (ثانية)
RAID_JOINS = 5          # عدد الداخلين
RAID_WINDOW = 12        # خلال كم ثانية
RAID_LOCK = 180         # مدة وضع الطوارئ (ثانية)

_flood = defaultdict(lambda: deque())      # (chat, user) -> أوقات الرسائل
_joins = defaultdict(lambda: deque())       # chat -> أوقات الدخول
_raid_until = {}                            # chat -> متى ينتهي وضع الطوارئ
_log_cursor = {}                            # chat -> آخر حدث مقروء من سجل الأدمن
_me_id = None


def _guard_chats():
    return set(db.get_setting("guard_chats", []))


def _is_guarded(chat_id):
    return chat_id in _guard_chats()


def _trusted(chat_id):
    return set(db.get_setting(f"guard_trusted:{chat_id}", []))


def _mute_rights(until):
    return ChatBannedRights(until_date=until, send_messages=True)


def _clear_rights():
    return ChatBannedRights(until_date=0, view_messages=False, send_messages=False)


async def _alert(client, text):
    try:
        await client.send_message("me", "🛡 **الدرع**\n" + text)
    except Exception:  # noqa: BLE001
        pass


def register(client):
    @client.on(events.NewMessage(outgoing=True, pattern=config.cmd("guard")))
    async def guard_cmd(event):
        arg = (event.pattern_match.group(1) or "").strip().lower()
        chats = _guard_chats()
        if arg in ("on", "تشغيل"):
            chats.add(event.chat_id)
            db.set_setting("guard_chats", list(chats))
            await respond(event, "🛡 الدرع **مفعّل** بهذي المجموعة.\n⚠️ خلّي اليوزربوت أدمن بصلاحيات حظر وحذف حتى يشتغل كامل.")
        elif arg in ("off", "ايقاف", "إيقاف"):
            chats.discard(event.chat_id)
            db.set_setting("guard_chats", list(chats))
            await respond(event, "🛡 الدرع **متوقف** هنا.")
        else:
            on = event.chat_id in chats
            tr = len(_trusted(event.chat_id))
            await respond(
                event,
                f"🛡 **حالة الدرع:** {'مفعّل ✅' if on else 'متوقف ⏹'}\n"
                f"• موثوقين: {tr}\n"
                f"• مضاد الفيضان: {FLOOD_MSGS} رسائل/{FLOOD_WINDOW}ث → كتم {FLOOD_MUTE // 60}د\n"
                f"• مضاد الهجوم: {RAID_JOINS} دخول/{RAID_WINDOW}ث → طوارئ {RAID_LOCK // 60}د\n"
                f"الأوامر: `{config.PREFIX}guard on/off` · `{config.PREFIX}trust` (بالرد)",
            )

    @client.on(events.NewMessage(outgoing=True, pattern=config.cmd("trust", has_args=False)))
    async def trust(event):
        if not event.is_reply:
            await respond(event, "رد على رسالة الشخص بـ `.trust`")
            return
        r = await event.get_reply_message()
        if not r or not r.sender_id:
            await respond(event, "ما كدرت أعرف الشخص.")
            return
        tr = _trusted(event.chat_id)
        tr.add(r.sender_id)
        db.set_setting(f"guard_trusted:{event.chat_id}", list(tr))
        await respond(event, f"✅ صار موثوق: `{r.sender_id}` — الدرع ما راح يراقب تصرفاته هنا.")

    @client.on(events.NewMessage(outgoing=True, pattern=config.cmd("untrust", has_args=False)))
    async def untrust(event):
        if not event.is_reply:
            await respond(event, "رد على الشخص بـ `.untrust`")
            return
        r = await event.get_reply_message()
        tr = _trusted(event.chat_id)
        if r and r.sender_id in tr:
            tr.discard(r.sender_id)
            db.set_setting(f"guard_trusted:{event.chat_id}", list(tr))
            await respond(event, "🗑️ انلغى التوثيق.")
        else:
            await respond(event, "هذا مو موثوق أصلاً.")

    @client.on(events.NewMessage(outgoing=True, pattern=config.cmd("trusted", has_args=False)))
    async def trusted(event):
        tr = _trusted(event.chat_id)
        if not tr:
            await respond(event, "ماكو موثوقين بعد. استعمل `.trust` بالرد على الأدمنية الأصليين.")
            return
        await respond(event, "🛡 **الموثوقين:**\n" + "\n".join(f"• `{u}`" for u in tr))

    # ---------------- مضاد الفيضان ----------------
    @client.on(events.NewMessage(incoming=True))
    async def antiflood(event):
        if event.is_private or not _is_guarded(event.chat_id) or not event.sender_id:
            return
        if event.sender_id == _me_id or event.sender_id in _trusted(event.chat_id):
            return
        now = time.time()
        dq = _flood[(event.chat_id, event.sender_id)]
        dq.append(now)
        while dq and now - dq[0] > FLOOD_WINDOW:
            dq.popleft()
        if len(dq) >= FLOOD_MSGS:
            dq.clear()
            try:
                await event.client(EditBannedRequest(event.chat_id, event.sender_id, _mute_rights(int(now) + FLOOD_MUTE)))
                await _alert(event.client, f"🔇 كتمت `{event.sender_id}` بسبب فيضان رسائل بمجموعة `{event.chat_id}`.")
            except Exception as e:  # noqa: BLE001
                await _alert(event.client, f"⚠️ محاولة فيضان من `{event.sender_id}` — ما كدرت أكتمه (صلاحيات؟): {e}")

    # ---------------- مضاد الهجوم الجماعي ----------------
    @client.on(events.ChatAction)
    async def antiraid(event):
        if not (event.user_joined or event.user_added):
            return
        if not _is_guarded(event.chat_id):
            return
        now = time.time()
        dq = _joins[event.chat_id]
        dq.append(now)
        while dq and now - dq[0] > RAID_WINDOW:
            dq.popleft()
        active = _raid_until.get(event.chat_id, 0) > now
        if len(dq) >= RAID_JOINS and not active:
            _raid_until[event.chat_id] = now + RAID_LOCK
            await _alert(event.client, f"🚨 هجوم محتمل بمجموعة `{event.chat_id}`! فعّلت وضع الطوارئ {RAID_LOCK // 60} دقيقة — راح أقيّد الداخلين الجداد.")
        if _raid_until.get(event.chat_id, 0) > now:
            try:
                uid = event.user_id
                if uid and uid != _me_id:
                    await event.client(EditBannedRequest(event.chat_id, uid, _mute_rights(int(now) + RAID_LOCK)))
            except Exception:  # noqa: BLE001
                pass


async def start_background(client):
    """مراقب سجل الأدمن: يرصد الطرد/الحظر/الترقية/الحذف من غير الموثوقين ويتصرّف."""
    global _me_id
    import asyncio

    me = await client.get_me()
    _me_id = me.id

    async def peer_id(p):
        return getattr(p, "user_id", None) or getattr(getattr(p, "peer", None), "user_id", None)

    async def watch():
        while True:
            for chat_id in list(_guard_chats()):
                try:
                    flt = ChannelAdminLogEventsFilter(ban=True, kick=True, unban=True, promote=True, demote=True, delete=True)
                    res = await client(GetAdminLogRequest(channel=chat_id, q="", min_id=_log_cursor.get(chat_id, 0), max_id=0, limit=15, events_filter=flt, admins=[]))
                except Exception:  # noqa: BLE001
                    continue  # مو أدمن أو ما نكدر نقرا السجل
                events_list = sorted(res.events, key=lambda e: e.id)
                trusted = _trusted(chat_id)
                for ev in events_list:
                    if ev.id <= _log_cursor.get(chat_id, 0):
                        continue
                    _log_cursor[chat_id] = ev.id
                    actor = ev.user_id
                    if actor == _me_id or actor in trusted:
                        continue
                    action = ev.action
                    name = type(action).__name__
                    try:
                        if "ToggleBan" in name:
                            newp = getattr(action, "new_participant", None)
                            if isinstance(newp, ChannelParticipantBanned):
                                target = await peer_id(newp)
                                await _alert(client, f"⛔ `{actor}` طرد/قيّد `{target}` بمجموعة `{chat_id}`. جاري الإرجاع…")
                                if target and db.get_setting("guard_autofix", True):
                                    await client(EditBannedRequest(chat_id, target, _clear_rights()))
                        elif "ToggleAdmin" in name:
                            newp = getattr(action, "new_participant", None)
                            if isinstance(newp, ChannelParticipantAdmin):
                                target = await peer_id(newp)
                                await _alert(client, f"👑 `{actor}` رقّى `{target}` أدمن بمجموعة `{chat_id}`! (غير موثوق). محاولة تنزيله…")
                                if target and db.get_setting("guard_autofix", True):
                                    await client(EditAdminRequest(chat_id, target, ChatAdminRights(), rank=""))
                        elif "Delete" in name:
                            await _alert(client, f"🗑️ `{actor}` حذف رسالة بمجموعة `{chat_id}` (غير موثوق).")
                    except Exception as e:  # noqa: BLE001
                        await _alert(client, f"⚠️ ما كدرت أرد على تصرّف `{actor}` بمجموعة `{chat_id}` (صلاحيات؟): {e}")
            await asyncio.sleep(5)

    asyncio.create_task(watch())
