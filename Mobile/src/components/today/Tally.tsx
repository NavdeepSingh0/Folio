import { View } from 'react-native';
import type { TodayColors } from '../../today/theme';
import type { TodayTask } from '../../today/types';

interface TallyProps {
  tasks: TodayTask[];
  colors: TodayColors;
}

export default function Tally({ tasks, colors }: TallyProps) {
  return (
    <View style={{ flexDirection: 'row', gap: 4, marginTop: 24 }}>
      {tasks.map(task => (
        <View
          key={task.id}
          style={{ flex: 1, height: 5, borderRadius: 3, backgroundColor: task.done ? colors.done : colors.border }}
        />
      ))}
    </View>
  );
}
