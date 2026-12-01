# 🤖 يوزربوت نظيف (Clean Telegram Userbot)

يوزربوت تيليجرام **مكتوب من الصفر بكود مكشوف** — تقدر تقرا كل سطر وتعرف شنو يسوي.
بدون أي باب خلفي، وبدون أي أداة مؤذية (ماكو spam ولا قصف ولا أعضاء وهميين ولا انتحال).

## ✨ الأوامر

| القسم | أمثلة |
|------|-------|
| عام | `.ping` · `.alive` · `.id` · `.help` · `.restart` |
| ردود تلقائية | `.setreply الكلمة \| الرد` · `.setreplyin` · `.delreply` · `.replies` |
| ذكاء اصطناعي | `.ai on/off` (رد آلي بالخاص) · `.ask سؤال` |
| اختصارات | `.setshort اسم \| النص` · `.s اسم` · `.shorts` |
| تنزيل | `.dl رابط` · `.mp3 رابط` (يوتيوب/تيك توك/انستغرام…) |
| حفظ | `.save` (بالرد) · `.setstore معرّف` |
| نسخ بين القنوات | `.addroute مصدر وجهة` · `.delroute` · `.routes` |
| مجموعات | `.tagall نص` |
| ترجمة | `.tr en` (بالرد) |
| أوامر وقتية | `.autobio نص` · `.autoname نص` (+ `on/off`) |
| ترحيب | `.setwelcome نص` · `.delwelcome` |
| حماية المجموعة | `.lock links` · `.unlock` · `.locks` |
| 🛡 الدرع (مضاد التطيير) | `.guard on/off` · `.guard status` · `.trust` (بالرد) · `.trusted` |

## 🚀 التشغيل

```bash
pip install -r requirements.txt

# بياناتك من https://my.telegram.org
export API_ID=123456
export API_HASH=xxxxxxxx

# ولّد جلستك (مرة وحدة)
python login.py          # راح يطبع لك SESSION

export SESSION="الجلسة_اللي_طلعت"
python userbot.py
```

مفاتيح الذكاء الاصطناعي **اختيارية** (يشتغل بدونها على Pollinations مجاناً):
`export GEMINI_KEY=...` أو `GROQ_KEY` أو `OPENROUTER_KEY`.

## 🔐 أمان
- **لا ترفع ملف الجلسة ولا `SESSION` لأي مكان عام.** نستعمل StringSession بمتغيّر بيئة.
- الكود ما يتصل بأي جهة غير تيليجرام ومزوّد الذكاء الاصطناعي اللي تختاره — افحص `llm.py` بنفسك.
- `userbot.db` و `downloads/` و `.session` كلها بـ `.gitignore`.

> استعمل البوت ضمن شروط تيليجرام ولقنواتك ومجموعاتك. أنت المسؤول عن استخدامه.
