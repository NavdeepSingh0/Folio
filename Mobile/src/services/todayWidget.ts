import TodayWidget from '../../modules/today-widget';
import { api, BASE_URL } from '../api';

let connecting: Promise<void> | null = null;

/** Gives the widget its own token, so it can sync without the app running. */
export function connectTodayWidget(userKey: string): Promise<void> {
  if (!TodayWidget) return Promise.resolve();
  const state = JSON.parse(TodayWidget.getState());
  if (state.userKey === userKey && state.hasToken) return Promise.resolve();
  connecting ??= api
    .createTodayToken()
    .then(({ token }) => TodayWidget!.configure(BASE_URL, token, userKey))
    .finally(() => {
      connecting = null;
    });
  return connecting;
}

export function clearTodayWidget(): void {
  TodayWidget?.clear().catch(e => console.warn('Could not clear the widget:', e));
}
