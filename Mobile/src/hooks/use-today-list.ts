import { useCallback, useEffect, useState } from 'react';
import { AppState } from 'react-native';
import TodayWidget from '../../modules/today-widget';
import { connectTodayWidget } from '../services/todayWidget';
import { useAuthStore } from '../store/authStore';
import type { TodayChange, TodayState } from '../today/types';

function readState(): TodayState | null {
  return TodayWidget ? JSON.parse(TodayWidget.getState()) : null;
}

/** The same on-device list the widget shows, so ticks in either place agree. */
export function useTodayList() {
  const userId = useAuthStore(s => s.user?.id);
  const [state, setState] = useState<TodayState | null>(readState);
  const [isRefreshing, setIsRefreshing] = useState(false);
  const [hasError, setHasError] = useState(false);

  const fetchToday = useCallback(async () => {
    if (!TodayWidget || !userId) return;
    setState(readState());
    try {
      await connectTodayWidget(userId);
      setState(JSON.parse(await TodayWidget.sync()));
      setHasError(false);
    } catch (e) {
      console.warn('Could not refresh today:', e);
      setHasError(true);
    }
  }, [userId]);

  useEffect(() => {
    fetchToday();
    const subscription = AppState.addEventListener('change', next => {
      if (next === 'active') fetchToday();
    });
    return () => subscription.remove();
  }, [fetchToday]);

  const handleRefresh = useCallback(async () => {
    setIsRefreshing(true);
    await fetchToday();
    setIsRefreshing(false);
  }, [fetchToday]);

  const handleChange = useCallback(
    async (change: TodayChange) => {
      if (!TodayWidget) return;
      setState(JSON.parse(await TodayWidget.addChange(JSON.stringify(change))));
      await fetchToday();
    },
    [fetchToday],
  );

  return { state, isRefreshing, hasError, handleRefresh, handleChange };
}
