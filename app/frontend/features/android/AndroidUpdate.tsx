import { useEffect, useState } from 'react';
import { language } from '../../i18n';
import './android.css';

const client = typeof navigator === 'undefined' ? null : navigator.userAgent.match(/PetCareAndroid\/(\d+)/);
export const androidVersion = client ? Number(client[1]) : null;

export type AndroidUpdateSetting = {
  enabled: boolean;
  minimum_version: number;
  download_path: string;
  deadline: string | null;
};

const copy = language === 'en' ? {
  title: 'A new version of PetCare is available',
  text: 'Please update the Android app within 45 days for the latest fixes.',
  days: (days: number) => `Recommended update window: ${days} ${days === 1 ? 'day' : 'days'} left.`,
  ended: 'The recommended update window has ended. You can still use PetCare.',
  close: 'Dismiss update reminder',
  action: 'Download update',
} : {
  title: 'Доступна новая версия PetCare',
  text: 'Обновите приложение в течение 45 дней, чтобы получить последние исправления.',
  days: (days: number) => `До рекомендуемой даты обновления: ${days} дн.`,
  ended: 'Рекомендуемый срок прошёл. PetCare по-прежнему доступен.',
  close: 'Закрыть напоминание об обновлении',
  action: 'Скачать обновление',
};

function localDay() {
  return new Intl.DateTimeFormat('sv-SE').format(new Date());
}

let shownToday = '';
const displayedKey = 'petcare.android.update-day';

function alreadyShown(day: string) {
  if (shownToday === day) return true;
  try { return localStorage.getItem(displayedKey) === day; } catch { return false; }
}

export function AndroidUpdate() {
  const [campaign, setCampaign] = useState<AndroidUpdateSetting | null>(null);

  useEffect(() => {
    if (androidVersion === null) return;
    let active = true;
    const refresh = async () => {
      if (document.hidden) return;
      try {
        const day = localDay();
        if (alreadyShown(day)) return;
        const response = await fetch('/api/v1/android/update', { cache: 'no-store', signal: AbortSignal.timeout(8000) });
        if (!response.ok) return;
        const config = await response.json() as AndroidUpdateSetting;
        if (!active || !config.enabled || !config.deadline || androidVersion >= config.minimum_version) return;
        if (alreadyShown(day)) return;
        shownToday = day;
        try { localStorage.setItem(displayedKey, day); } catch { /* remember in the open page */ }
        setCampaign(config);
      } catch { /* an unavailable update feed does not block the app */ }
    };
    void refresh();
    document.addEventListener('visibilitychange', refresh);
    const timer = window.setInterval(refresh, 60_000);
    return () => {
      active = false;
      document.removeEventListener('visibilitychange', refresh);
      window.clearInterval(timer);
    };
  }, []);

  if (!campaign || !campaign.deadline) return null;
  const days = Math.ceil((Date.parse(campaign.deadline) - Date.now()) / 86_400_000);
  return <aside className="android-update" aria-label={copy.title}>
    <button type="button" aria-label={copy.close} onClick={() => setCampaign(null)}>×</button>
    <h2>{copy.title}</h2>
    <p>{copy.text}</p>
    {/^\/static\/[a-zA-Z0-9._-]+\.apk$/.test(campaign.download_path) &&
      <a className="btn primary" href={campaign.download_path}>{copy.action}</a>}
    <small>{days > 0 ? copy.days(days) : copy.ended}</small>
  </aside>;
}
