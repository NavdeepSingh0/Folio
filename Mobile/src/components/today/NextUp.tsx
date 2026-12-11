import { Pressable, Text, View } from 'react-native';
import { fonts, type TodayColors } from '../../today/theme';
import type { TodayTask } from '../../today/types';

interface NextUpProps {
  task: TodayTask;
  colors: TodayColors;
  onDone: () => void;
}

export default function NextUp({ task, colors, onDone }: NextUpProps) {
  return (
    <View style={{ marginTop: 36 }}>
      <Text style={{ fontFamily: fonts.sans, fontSize: 14, lineHeight: 20, color: colors.dim }}>
        {task.timeLabel ? `Next up · ${task.timeLabel}` : 'Next up'}
      </Text>
      <Text style={{ fontFamily: fonts.serif, fontSize: 30, lineHeight: 38, marginTop: 4 }}>
        {/* Non-breaking spaces stand in for the span's 6px side padding */}
        <Text style={{ backgroundColor: colors.highlight, color: colors.highlightInk }}>
          {` ${task.title} `}
        </Text>
      </Text>
      <Pressable
        onPress={onDone}
        accessibilityRole="button"
        style={({ pressed }) => ({
          alignSelf: 'flex-start',
          marginTop: 16,
          minHeight: 44,
          paddingHorizontal: 24,
          borderRadius: 999,
          justifyContent: 'center',
          backgroundColor: colors.accent,
          opacity: pressed ? 0.8 : 1,
        })}
      >
        <Text style={{ fontFamily: fonts.sansSemiBold, fontSize: 16, color: colors.onAccent }}>
          Done — tick it off
        </Text>
      </Pressable>
    </View>
  );
}
