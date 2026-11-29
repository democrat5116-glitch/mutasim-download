"""
أداة توليد جلسة الدخول كنص (StringSession) — مرة وحدة.
شغّلها محلياً:  python login.py
وراح تطلب رقمك والكود، وتطبع لك SESSION. احفظه كمتغيّر بيئة ولا ترفعه لمكان عام.
"""
from telethon import TelegramClient
from telethon.sessions import StringSession

import config


def main():
    api_id = config.API_ID or int(input("API_ID: ").strip())
    api_hash = config.API_HASH or input("API_HASH: ").strip()
    print("\nراح يطلب رقمك وكود التحقق…\n")
    with TelegramClient(StringSession(), api_id, api_hash) as client:
        session = client.session.save()
        me = client.get_me()
        print("\n================= جلستك جاهزة =================")
        print("الاسم:", me.first_name, "| المعرّف:", me.id)
        print("\nSESSION=")
        print(session)
        print("\nاحفظه كمتغيّر بيئة باسم SESSION. لا ترفعه لمستودع عام!")
        print("================================================")


if __name__ == "__main__":
    main()
