import { useState } from 'react';
import { Pressable, Text, TextInput, View, type TextInputProps } from 'react-native';
import { fonts, type TodayColors } from '../../today/theme';

interface AddTaskFormProps {
  colors: TodayColors;
  onAdd: (title: string, timeLabel: string, category: string) => void;
}

export default function AddTaskForm({ colors, onAdd }: AddTaskFormProps) {
  const [title, setTitle] = useState('');
  const [timeLabel, setTimeLabel] = useState('');
  const [category, setCategory] = useState('');
  const [focused, setFocused] = useState('');
  const canAdd = title.trim().length > 0;

  const handleSubmit = () => {
    if (!canAdd) return;
    onAdd(title.trim(), timeLabel.trim(), category.trim() || 'Today');
    setTitle('');
    setTimeLabel('');
    setCategory('');
  };

  const inputProps = (name: string): TextInputProps => ({
    onFocus: () => setFocused(name),
    onBlur: () => setFocused(''),
    onSubmitEditing: handleSubmit,
    placeholderTextColor: colors.dim,
    selectionColor: colors.done,
    style: {
      fontFamily: fonts.sans,
      fontSize: 16,
      color: colors.text,
      paddingVertical: 10,
      paddingHorizontal: 0,
      borderBottomWidth: 1,
      borderColor: focused === name ? colors.done : colors.border,
    },
  });

  return (
    <View style={{ gap: 8 }}>
      <TextInput {...inputProps('title')} value={title} onChangeText={setTitle} maxLength={120} placeholder="What needs doing?" />
      <View style={{ flexDirection: 'row', gap: 16 }}>
        <View style={{ flex: 1 }}>
          <TextInput {...inputProps('time')} value={timeLabel} onChangeText={setTimeLabel} maxLength={40} placeholder="Time (optional)" />
        </View>
        <View style={{ flex: 1 }}>
          <TextInput {...inputProps('category')} value={category} onChangeText={setCategory} maxLength={40} placeholder="Category" />
        </View>
      </View>
      <Pressable
        onPress={handleSubmit}
        disabled={!canAdd}
        accessibilityRole="button"
        style={{
          alignSelf: 'flex-start',
          marginTop: 8,
          minHeight: 44,
          paddingHorizontal: 24,
          borderRadius: 999,
          justifyContent: 'center',
          backgroundColor: colors.accent,
          opacity: canAdd ? 1 : 0.4,
        }}
      >
        <Text style={{ fontFamily: fonts.sansSemiBold, fontSize: 16, color: colors.onAccent }}>Add to today</Text>
      </Pressable>
    </View>
  );
}
