import { requireOptionalNativeModule } from 'expo';

export interface TodayWidgetModule {
  getState(): string;
  configure(baseUrl: string, token: string, userKey: string): Promise<void>;
  sync(): Promise<string>;
  addChange(change: string): Promise<string>;
  clear(): Promise<void>;
}

// Android only; null everywhere else
export default requireOptionalNativeModule<TodayWidgetModule>('TodayWidget');
