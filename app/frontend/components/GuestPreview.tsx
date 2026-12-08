import type { ReactNode } from 'react';
import { language, uiText } from '../i18n';
import { LanguagePicker } from '../i18n/LanguagePicker';
import { BetaFeedbackButton } from './BetaFeedback';

const sections = [
  { name: uiText("Питомцы"), icon: 'paw', detail: uiText("Карточки питомцев и совместный уход") },
  { name: uiText("Здоровье"), icon: 'heart', detail: uiText("Прививки, назначения и документы") },
  { name: uiText("Питание"), icon: 'food', detail: uiText("Рацион и расписание кормлений") },
  { name: uiText("Уход"), icon: 'clock', detail: uiText("Напоминания и история ухода") },
  { name: uiText("Друзья"), icon: 'spark', detail: uiText("Анкеты и поиск компании") },
];

export function LockIcon() {
  return <svg className="guest-lock-icon" aria-hidden="true"><use href="#lock" /></svg>;
}

export function GuestPreview({ greeting }: { greeting: ReactNode }) {
  return <section className="guest-preview" id="guest-preview" aria-labelledby="guest-preview-title" hidden>
    <div className="guest-language"><LanguagePicker /></div>
    <div className="guest-intro">
      <header>
        <h1 id="guest-preview-title">{uiText("Здоровье и уход за питомцем — в одном месте")}</h1>
        <p>{uiText("Храните медицинские записи, планируйте процедуры и делитесь заботой с семьёй.")}</p>
        <div className="guest-actions">
          <button type="button" className="btn primary" id="guest-create-account" aria-haspopup="dialog">{uiText("Создать аккаунт")}</button>
          <button type="button" className="btn" id="guest-sign-in" aria-haspopup="dialog">{uiText("Войти")}</button>
        </div>
      </header>
      <article className="guest-example" aria-labelledby="guest-example-title">
        <p className="guest-example-label">{uiText("Пример")}</p>
        <h2 id="guest-example-title"><svg aria-hidden="true"><use href="#paw" /></svg>{uiText("Луна · кошка")}</h2>
        <div className="guest-example-event">
          <svg aria-hidden="true"><use href="#clock" /></svg>
          <div><small>{uiText("Ближайшая процедура")}</small><strong>{uiText("Прививка")}</strong><span>{uiText("Завтра, 18:00")}</span></div>
        </div>
      </article>
    </div>
    {greeting}
    <p id="guest-preview-hint">{uiText("Разделы доступны после входа или регистрации.")}</p>
    <ul className="guest-grid">
      {sections.map(section => <li key={section.name}>
        <button type="button" className="guest-card" data-guest-lock aria-haspopup="dialog" aria-describedby="guest-preview-hint">
          <span className="guest-card-symbol"><svg aria-hidden="true"><use href={'#' + section.icon} /></svg></span>
          <span className="guest-card-copy"><strong>{section.name}</strong><small>{section.detail}</small></span>
          <LockIcon />
        </button>
      </li>)}
    </ul>
    <div className="guest-feedback">
      <a href={language === 'en' ? '/about?lang=en' : '/about'}>{uiText("О возможностях PetCare")}</a>
      <BetaFeedbackButton />
    </div>
  </section>;
}
