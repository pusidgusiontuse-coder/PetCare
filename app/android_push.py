"""Firebase HTTP v1 delivery for Android sessions."""
import hashlib
import hmac
import json
import os
import re
from pathlib import Path
from threading import Lock
from time import time

import httpx
import jwt

from settings import SECRET_KEY

PREFIX = 'fcm:'
OAUTH_URL = 'https://oauth2.googleapis.com/token'
OAUTH_SCOPE = 'https://www.googleapis.com/auth/firebase.messaging'
SESSION_LIFETIME_SECONDS = 3600
_token_lock = Lock()
_cached: tuple[str, str, str, float] | None = None


class UnregisteredToken(Exception):
    """The recipient should be removed from the delivery list."""


def configured():
    return bool(os.getenv('PETCARE_FCM_CREDENTIALS_FILE'))


def binding(session_id):
    return hmac.new(SECRET_KEY.encode(), f'android:{session_id}'.encode(), hashlib.sha256).hexdigest()


def oauth_token(timeout):
    global _cached
    path = os.environ['PETCARE_FCM_CREDENTIALS_FILE']
    with _token_lock:
        now = int(time())
        if _cached and _cached[0] == path and _cached[3] > now + 60:
            return _cached[1:3]
        credential = json.loads(Path(path).read_text())
        project = credential['project_id']
        if credential.get('type') != 'service_account' or not re.fullmatch(r'[a-z0-9-]{6,30}', project):
            raise ValueError('Invalid Firebase service account configuration')
        assertion = jwt.encode(
            {'iss': credential['client_email'], 'scope': OAUTH_SCOPE, 'aud': OAUTH_URL,
             'iat': now, 'exp': now + SESSION_LIFETIME_SECONDS},
            credential['private_key'], algorithm='RS256',
        )
        response = httpx.post(OAUTH_URL, data={
            'grant_type': 'urn:ietf:params:oauth:grant-type:jwt-bearer', 'assertion': assertion,
        }, timeout=timeout)
        response.raise_for_status()
        access = response.json()
        token = access['access_token']
        _cached = (path, project, token, now + int(access['expires_in']))
        return project, token


def send(data, title, body, tag, page, timeout):
    project, auth = oauth_token(timeout)
    response = httpx.post(
        f'https://fcm.googleapis.com/v1/projects/{project}/messages:send',
        headers={'Authorization': 'Bearer ' + auth},
        json={'message': {
            'token': data['token'],
            'android': {'priority': 'HIGH', 'ttl': '3600s'},
            'data': {'title': title[:120], 'body': body[:200], 'tag': tag,
                     'page': page, 'binding': binding(data['session_id'])},
        }},
        timeout=timeout,
    )
    if response.status_code == 404:
        details = response.json().get('error', {}).get('details', [])
        if any(item.get('errorCode') == 'UNREGISTERED' for item in details):
            raise UnregisteredToken
    response.raise_for_status()
