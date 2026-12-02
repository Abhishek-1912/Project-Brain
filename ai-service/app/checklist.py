"""The decisions every software project has to make. Each analysis gives a verdict on every one of them,
so gap questions are found the same way each time instead of depending on what the model thinks of."""

# id, category, essential, what has to be decided
CHECKLIST: tuple[tuple[str, str, bool, str], ...] = (
    ("USERS_ROLES", "Users and access", True, "who uses the system and what each role may do"),
    ("AUTHENTICATION", "Users and access", True, "how people sign in, or that nobody does"),
    ("DATABASE", "Data", True, "which single database stores the data"),
    ("FRONTEND_STACK", "Technology", True, "which frontend technology is used"),
    ("BACKEND_STACK", "Technology", True, "which backend language and framework are used"),
    ("FILE_STORAGE", "Data", False, "where uploaded files and images are kept, and their limits"),
    ("EMAIL", "Integrations", False, "which service sends email, and to whom"),
    ("HOSTING", "Delivery", True, "where each part is deployed and who pays for it"),
    ("ERROR_HANDLING", "Quality", False, "what users see and what is recorded when something fails"),
    ("SECURITY", "Quality", True, "how public forms, secrets and personal data are protected"),
    ("PERFORMANCE", "Quality", False, "expected traffic and speed"),
    ("BACKUPS", "Data", False, "how data is backed up and restored"),
    ("TESTING", "Delivery", False, "how the work is tested and accepted"),
    ("ACCESSIBILITY", "Quality", False, "accessibility and supported devices and browsers"),
    ("SEO", "Quality", False, "search engine needs of public pages"),
)

BY_ID = {item[0]: item for item in CHECKLIST}


def describe() -> str:
    return "\n".join(f"- {item_id}: {description}" for item_id, _, _, description in CHECKLIST)
