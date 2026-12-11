export interface TodayTask {
  id: number;
  title: string;
  note?: string | null;
  timeLabel?: string | null;
  category?: string | null;
  kind?: string | null;
  source?: string | null;
  done: boolean;
}

export interface TodayCommitment {
  kind: string;
  label: string;
  doneThisWeek: number;
  target: number | null;
  addedToday: boolean;
  doneToday: boolean;
}

export interface TodayList {
  date: string;
  isSynced: boolean;
  tasks: TodayTask[];
  doneCount: number;
  totalCount: number;
  nextTask: TodayTask | null;
  commitments: TodayCommitment[];
}

export interface TodayState {
  userKey: string;
  hasToken: boolean;
  isOnline: boolean;
  pendingCount: number;
  notice: string;
  hasList: boolean;
  list: TodayList;
}

export type TodayChange =
  | { type: 'toggle'; taskId: number; done: boolean }
  | { type: 'move'; taskId: number }
  | { type: 'add'; title: string; timeLabel: string; category: string }
  | { type: 'commitment'; kind: string };
