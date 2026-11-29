"""
الإعدادات العامة لليوزربوت.
كل القيم الحساسة تجي من متغيرات البيئة (Environment Variables) — لا تكتب مفاتيحك داخل الكود،
ولا ترفع ملف الجلسة لمستودع عام.
"""
import os
import re

# --- بيانات تيليجرام (من https://my.telegram.org) ---
API_ID = int(os.getenv("API_ID", "0") or "0")
API_HASH = os.getenv("API_HASH", "")

# جلسة الدخول كنص (StringSession). ولّدها بتشغيل: python login.py
SESSION = os.getenv("SESSION", "")

# بادئة الأوامر، الافتراضي نقطة: .ping
PREFIX = os.getenv("CMD_PREFIX", ".")

# معرّف المالك (اختياري). يُملأ تلقائياً عند التشغيل إذا تُرك فارغاً.
OWNER_ID = int(os.getenv("OWNER_ID", "0") or "0")

# --- مفاتيح الذكاء الاصطناعي (كلها اختيارية ومجانية) ---
# إذا ما عندك أي مفتاح، يشتغل تلقائياً على Pollinations بدون مفتاح.
GEMINI_KEY = os.getenv("GEMINI_KEY", "")
GROQ_KEY = os.getenv("GROQ_KEY", "")
OPENROUTER_KEY = os.getenv("OPENROUTER_KEY", "")

# شخصية الرد الآلي بالخاص
AI_PERSONA = os.getenv(
    "AI_PERSONA",
    "أنت مساعد شخصي يرد نيابة عن صاحب الحساب برسائل قصيرة ومهذبة باللهجة العراقية. "
    "لا تدّعي أنك صاحب الحساب نفسه، وقل إنك مساعده الآلي إذا سُئلت.",
)

# مجلد التخزين المؤقت للتنزيلات
DOWNLOAD_DIR = os.getenv("DOWNLOAD_DIR", "downloads")


def cmd(name: str, has_args: bool = True) -> re.Pattern:
    """يبني نمط أمر يبدأ بالبادئة، ويشتغل فقط من رسائلك أنت (outgoing)."""
    if has_args:
        return re.compile(rf"^{re.escape(PREFIX)}{name}(?:\s+(.*))?$", re.DOTALL | re.IGNORECASE)
    return re.compile(rf"^{re.escape(PREFIX)}{name}$", re.IGNORECASE)


def ensure_config():
    missing = []
    if not API_ID:
        missing.append("API_ID")
    if not API_HASH:
        missing.append("API_HASH")
    if not SESSION:
        missing.append("SESSION")
    return missing
