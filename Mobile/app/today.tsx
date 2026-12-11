import { useState } from 'react';
import { RefreshControl, ScrollView, Text, useColorScheme, useWindowDimensions, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { StatusBar } from 'expo-status-bar';
import AddTaskForm from '../src/components/today/AddTaskForm';
import CommitmentRow from '../src/components/today/CommitmentRow';
import NextUp from '../src/components/today/NextUp';
import SheetSection from '../src/components/today/SheetSection';
import Tally from '../src/components/today/Tally';
import TaskRow from '../src/components/today/TaskRow';
import { useTodayList } from '../src/hooks/use-today-list';
import { useThemeStore } from '../src/store/themeStore';
import { formatCloseness, formatDay, formatNextNudge } from '../src/today/format';
import { darkColors, fonts, lightColors } from '../src/today/theme';
import type { TodayTask } from '../src/today/types';

export default function TodayScreen() {
  const theme = useThemeStore(s => s.theme);
  const systemScheme = useColorScheme();
  const isDark = theme === 'dark' || (theme === 'system' && systemScheme === 'dark');
  const colors = isDark ? darkColors : lightColors;
  const { width } = useWindowDimensions();
  const { state, isRefreshing, hasError, handleRefresh, handleChange } = useTodayList();
  const [movedMessage, setMovedMessage] = useState('');

  const dim = { fontFamily: fonts.sans, fontSize: 14, lineHeight: 20, color: colors.dim };
  const groupTitle = { fontFamily: fonts.serif, fontSize: 22, lineHeight: 28, color: colors.text, marginBottom: 8 };

  if (!state) {
    return (
      <SafeAreaView style={{ flex: 1, backgroundColor: colors.bg, padding: 20 }}>
        <Text style={dim}>Today's List is available in the Android app.</Text>
      </SafeAreaView>
    );
  }

  const { list } = state;
  const pending = list.tasks.filter(t => !t.done);
  const done = list.tasks.filter(t => t.done);
  const next = list.nextTask;

  const toggle = (task: TodayTask) => handleChange({ type: 'toggle', taskId: task.id, done: !task.done });
  const move = (task: TodayTask) => {
    setMovedMessage(`${task.title} moved to tomorrow. Today's list is lighter.`);
    handleChange({ type: 'move', taskId: task.id });
  };

  const status = !state.isOnline || hasError
    ? "Can't reach Folio right now. Changes are saved and will sync."
    : state.notice;

  return (
    <SafeAreaView edges={['top', 'left', 'right']} style={{ flex: 1, backgroundColor: colors.bg }}>
      <StatusBar style={isDark ? 'light' : 'dark'} />
      <ScrollView
        keyboardShouldPersistTaps="handled"
        automaticallyAdjustKeyboardInsets
        refreshControl={
          <RefreshControl
            refreshing={isRefreshing}
            onRefresh={handleRefresh}
            colors={[colors.done]}
            progressBackgroundColor={colors.bg}
          />
        }
        contentContainerStyle={{
          width: '100%',
          maxWidth: 672,
          alignSelf: 'center',
          paddingHorizontal: width >= 640 ? 32 : 20,
          paddingTop: 36,
          paddingBottom: 48,
        }}
      >
        <Text style={{ fontFamily: fonts.serif, fontSize: 36, lineHeight: 40, color: colors.text }}>
          {formatDay(list.date)}
        </Text>
        <Text style={{ ...dim, fontSize: 15, marginTop: 8 }}>
          {`${list.doneCount} of ${list.totalCount} done · next nudge around ${formatNextNudge()}`}
        </Text>
        {status !== '' && <Text style={{ ...dim, marginTop: 8 }}>{status}</Text>}

        {list.totalCount > 0 ? (
          <>
            <Tally tasks={list.tasks} colors={colors} />
            <Text style={{ fontFamily: fonts.serifItalic, fontSize: 19, lineHeight: 26, color: colors.text, marginTop: 12 }}>
              {formatCloseness(list.doneCount, list.totalCount)}
            </Text>
          </>
        ) : (
          <Text style={{ fontFamily: fonts.serifItalic, fontSize: 19, lineHeight: 26, color: colors.text, marginTop: 24 }}>
            {list.isSynced ? "Today's list is empty." : "Waiting for today's list from Muse."}
          </Text>
        )}

        {next && <NextUp task={next} colors={colors} onDone={() => toggle(next)} />}
        {movedMessage !== '' && <Text style={{ ...dim, marginTop: 16 }}>{movedMessage}</Text>}

        {pending.length > 0 && (
          <View style={{ marginTop: 44 }}>
            <Text style={groupTitle}>Still to do</Text>
            <View style={{ borderTopWidth: 1, borderColor: colors.border }}>
              {pending.map(task => (
                <TaskRow
                  key={task.id}
                  task={task}
                  isNext={task.id === next?.id}
                  colors={colors}
                  onToggle={() => toggle(task)}
                  onMove={() => move(task)}
                />
              ))}
            </View>
          </View>
        )}

        {done.length > 0 && (
          <View style={{ marginTop: 36 }}>
            <Text style={groupTitle}>Done today</Text>
            <View style={{ borderTopWidth: 1, borderColor: colors.border }}>
              {done.map(task => (
                <TaskRow key={task.id} task={task} isNext={false} colors={colors} onToggle={() => toggle(task)} />
              ))}
            </View>
          </View>
        )}

        <SheetSection title="Add" colors={colors}>
          <AddTaskForm
            colors={colors}
            onAdd={(title, timeLabel, category) => handleChange({ type: 'add', title, timeLabel, category })}
          />
        </SheetSection>

        {list.commitments.length > 0 && (
          <SheetSection title="This week" colors={colors}>
            {list.commitments.map(commitment => (
              <CommitmentRow
                key={commitment.kind}
                commitment={commitment}
                colors={colors}
                onAdd={() => handleChange({ type: 'commitment', kind: commitment.kind })}
              />
            ))}
          </SheetSection>
        )}
      </ScrollView>
    </SafeAreaView>
  );
}
