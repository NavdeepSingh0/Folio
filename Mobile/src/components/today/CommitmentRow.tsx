import { Pressable, Text, View } from 'react-native';
import Svg, { Line } from 'react-native-svg';
import { fonts, type TodayColors } from '../../today/theme';
import type { TodayCommitment } from '../../today/types';

interface CommitmentRowProps {
  commitment: TodayCommitment;
  colors: TodayColors;
  onAdd: () => void;
}

export default function CommitmentRow({ commitment, colors, onAdd }: CommitmentRowProps) {
  const { label, doneThisWeek, target, addedToday, doneToday } = commitment;
  const count = target ? `${doneThisWeek} / ${target} days` : `${doneThisWeek} this week`;
  const action = doneToday ? 'Done today ✓' : addedToday ? "On today's list" : '+ Add to today';

  return (
    <View style={{ flexDirection: 'row', alignItems: 'center', gap: 8, paddingVertical: 10 }}>
      <Text numberOfLines={2} style={{ fontFamily: fonts.sans, fontSize: 16, color: colors.text, flexShrink: 1 }}>
        {label}
      </Text>
      <View style={{ flex: 1, minWidth: 12, opacity: 0.5 }}>
        <Svg width="100%" height={2}>
          <Line x1="0" y1="1" x2="100%" y2="1" stroke={colors.dim} strokeWidth={1.5} strokeDasharray="1.5,3" />
        </Svg>
      </View>
      <Text numberOfLines={1} style={{ fontFamily: fonts.mono, fontSize: 14, color: colors.dim, flexShrink: 0 }}>
        {count}
      </Text>
      <Pressable onPress={onAdd} disabled={addedToday} hitSlop={8} accessibilityRole="button" style={{ width: 96 }}>
        <Text
          numberOfLines={1}
          adjustsFontSizeToFit
          style={{
            fontFamily: fonts.sansSemiBold,
            fontSize: 14,
            textAlign: 'right',
            color: doneToday ? colors.done : addedToday ? colors.dim : colors.text,
          }}
        >
          {action}
        </Text>
      </Pressable>
    </View>
  );
}
