import { Pressable, Text, View } from 'react-native';
import { Check } from 'lucide-react-native';
import { formatMeta } from '../../today/format';
import { fonts, type TodayColors } from '../../today/theme';
import type { TodayTask } from '../../today/types';

interface TaskRowProps {
  task: TodayTask;
  isNext: boolean;
  colors: TodayColors;
  onToggle: () => void;
  onMove?: () => void;
}

export default function TaskRow({ task, isNext, colors, onToggle, onMove }: TaskRowProps) {
  const meta = formatMeta(task);
  const borderColor = task.done ? colors.done : isNext ? colors.text : colors.dim;
  const fill = task.done ? colors.done : isNext ? colors.highlight : 'transparent';

  return (
    <View style={{ flexDirection: 'row', gap: 12, paddingVertical: 10, borderBottomWidth: 1, borderColor: colors.border }}>
      <Pressable
        onPress={onToggle}
        hitSlop={12}
        accessibilityRole="checkbox"
        accessibilityState={{ checked: task.done }}
        accessibilityLabel={task.title}
        style={{
          width: 24,
          height: 24,
          borderRadius: 6,
          borderWidth: 1.5,
          borderColor,
          backgroundColor: fill,
          alignItems: 'center',
          justifyContent: 'center',
        }}
      >
        {task.done && <Check size={16} strokeWidth={3} color="#ffffff" />}
      </Pressable>

      <View style={{ flex: 1 }}>
        <Text
          onPress={onToggle}
          style={{
            fontFamily: fonts.sansMedium,
            fontSize: 17,
            lineHeight: 24,
            color: task.done ? colors.dim : colors.text,
            textDecorationLine: task.done ? 'line-through' : 'none',
          }}
        >
          {task.title}
        </Text>
        {meta !== '' && (
          <Text style={{ fontFamily: fonts.sans, fontSize: 14, lineHeight: 20, color: colors.dim }}>{meta}</Text>
        )}
        {onMove && (
          <Pressable onPress={onMove} hitSlop={8} accessibilityRole="button" style={{ alignSelf: 'flex-start', marginTop: 6 }}>
            <Text style={{ fontFamily: fonts.sansSemiBold, fontSize: 14, lineHeight: 20, color: colors.dim }}>
              Tomorrow →
            </Text>
          </Pressable>
        )}
      </View>
    </View>
  );
}
