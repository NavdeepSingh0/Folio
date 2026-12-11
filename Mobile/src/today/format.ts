import type { TodayTask } from './types';

const WEEKDAYS = ['Sunday', 'Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday'];
const MONTHS = [
  'January', 'February', 'March', 'April', 'May', 'June',
  'July', 'August', 'September', 'October', 'November', 'December',
];
// Muse nudges at 21 minutes past these hours, Asia/Kolkata
const NUDGE_HOURS = [8, 11, 14, 17, 20];
const IST_OFFSET_MS = 5.5 * 60 * 60 * 1000;

/** "Friday, 11 December" from "2026-12-11". */
export function formatDay(date: string): string {
  const [year, month, day] = date.split('-').map(Number);
  const weekday = new Date(Date.UTC(year, month - 1, day)).getUTCDay();
  return `${WEEKDAYS[weekday]}, ${day} ${MONTHS[month - 1]}`;
}

export function formatNextNudge(now: Date = new Date()): string {
  const ist = new Date(now.getTime() + IST_OFFSET_MS);
  const minutes = ist.getUTCHours() * 60 + ist.getUTCMinutes();
  const hour = NUDGE_HOURS.find(h => h * 60 + 21 > minutes) ?? NUDGE_HOURS[0];
  return `${hour % 12 || 12}:21 ${hour < 12 ? 'am' : 'pm'}`;
}

/** Wording copied from the Muse space. */
export function formatCloseness(done: number, total: number): string {
  if (total === 0) return 'Nothing on the list yet.';
  if (done >= total) return "All of it. That's a full day, done.";
  if (done === 0) return 'Start anywhere — one tick moves it.';
  const share = done / total;
  if (share < 0.34) return "Underway. It's about how close you get.";
  if (share < 0.67) return 'Past the halfway feel of it. Keep going.';
  return "Close now. Whatever's left, you've already got most of today.";
}

export function formatMeta(task: TodayTask): string {
  return [task.timeLabel, task.category, task.source === 'carry' ? 'Carried over' : '', task.note]
    .filter(Boolean)
    .join(' · ');
}
