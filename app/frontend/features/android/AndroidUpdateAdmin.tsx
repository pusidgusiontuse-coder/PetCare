import { useEffect, useState, type FormEvent } from 'react';
import { language, formatLocale, uiText } from '../../i18n';
import type { AndroidUpdateSetting } from './AndroidUpdate';

type Request = <T>(endpoint: string, options?: RequestInit) => Promise<T | null>;

const copy = language === 'en' ? {
  heading: 'Android update reminder', enabled: 'Show to users with an older APK',
  version: 'Minimum build number', path: 'APK path on PetCare',
  hint: 'Example: build 3 shows the reminder to builds 1 and 2. The reminder does not block access.',
  saved: 'Update reminder saved.', failed: 'Could not load the update reminder.',
} : {
  heading: 'Баннер обновления Android', enabled: 'Показывать пользователям старых APK',
  version: 'Минимальный номер сборки', path: 'Путь к APK на PetCare',
  hint: 'Например, номер 3 покажет баннер сборкам 1 и 2. Баннер не блокирует доступ.',
  saved: 'Настройки баннера сохранены.', failed: 'Не удалось загрузить настройки баннера.',
};

export function AndroidUpdateAdmin({ api }: { api: Request }) {
  const [config, setConfig] = useState<AndroidUpdateSetting | null>(null);
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState('');
  useEffect(() => {
    const controller = new AbortController();
    void api<AndroidUpdateSetting>('/admin/android/update', { signal: controller.signal })
      .then(value => { if (!controller.signal.aborted) setConfig(value); })
      .catch(() => { if (!controller.signal.aborted) setMessage(copy.failed); });
    return () => controller.abort();
  }, [api]);

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!config || busy) return;
    const fields = new FormData(event.currentTarget);
    setBusy(true);
    setMessage('');
    try {
      const updated = await api<AndroidUpdateSetting>('/admin/android/update', {
        method: 'PUT',
        body: JSON.stringify({
          enabled: fields.has('enabled'),
          minimum_version: Number(fields.get('minimum_version')),
          download_path: String(fields.get('download_path')).trim(),
        }),
      });
      if (updated) { setConfig(updated); setMessage(copy.saved); }
    } catch (error) { setMessage(error instanceof Error ? error.message : copy.failed); }
    finally { setBusy(false); }
  }

  return <section className="admin-panel">
    <h2>{copy.heading}</h2>
    <p className="admin-muted">{copy.hint}</p>
    {config && <form className="admin-fields" onSubmit={submit}>
      <label><span><input type="checkbox" name="enabled" defaultChecked={config.enabled} /> {copy.enabled}</span></label>
      <label>{copy.version}<input type="number" name="minimum_version" min={1} max={1000000} required defaultValue={config.minimum_version} /></label>
      <label>{copy.path}<input name="download_path" placeholder="/static/petcare.apk" maxLength={180} defaultValue={config.download_path} /></label>
      {config.deadline && <p className="admin-muted"><time dateTime={config.deadline}>{new Date(config.deadline).toLocaleDateString(formatLocale)}</time></p>}
      <button type="submit" className="admin-primary" disabled={busy}>{uiText('Сохранить')}</button>
    </form>}
    <p role="status">{message}</p>
  </section>;
}
