"""Android release announcements and readable sign-in device labels."""
import json
import re
from datetime import datetime, timedelta, timezone

from pydantic import BaseModel, Field
from sqlalchemy.orm import Session

import models

UPDATE_KEY = 'android_update'
ANDROID_APP = re.compile(r'PetCareAndroid/(\d+) \((Android [\d.]+); ([\w .-]{1,45})\)', re.ASCII)


class UpdateSetting(BaseModel):
    enabled: bool = False
    minimum_version: int = Field(ge=1, le=1000000, default=2)
    download_path: str = Field(default='', max_length=180, pattern=r'^(|/static/[a-zA-Z0-9._-]+\.apk)$')


def update_config(db: Session) -> dict:
    row = db.get(models.SiteSetting, UPDATE_KEY)
    return json.loads(row.value) if row else {**UpdateSetting().model_dump(), 'deadline': None}


def publish_update(db: Session, config: UpdateSetting) -> dict:
    previous = update_config(db)
    deadline = previous['deadline']
    if config.enabled and (not previous['enabled'] or previous['minimum_version'] != config.minimum_version):
        deadline = (datetime.now(timezone.utc) + timedelta(days=45)).isoformat()
    result = {**config.model_dump(), 'deadline': deadline if config.enabled else None}
    from login_guard import insert_if_absent
    insert_if_absent(db, models.SiteSetting.__table__, UPDATE_KEY, value='{}')
    db.get(models.SiteSetting, UPDATE_KEY).value = json.dumps(result, separators=(',', ':'))
    return result


def device_label(agent: str) -> str:
    app = ANDROID_APP.search(agent)
    if app:
        version, platform, model = app.groups()
        return f'PetCare Android · {model} · {platform} · build {version}'[:200]
    android = re.search(r'Android ([\d.]+)', agent)
    if android and '; wv)' in agent:
        return 'Android ' + android[1] + ' · WebView'
    return agent[:200] or 'Браузер'
