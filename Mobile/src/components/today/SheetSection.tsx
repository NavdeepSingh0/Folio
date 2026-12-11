import type { ReactNode } from 'react';
import { Text, View } from 'react-native';
import { fonts, type TodayColors } from '../../today/theme';

interface SheetSectionProps {
  title: string;
  colors: TodayColors;
  children: ReactNode;
}

/** The lower sections: a hairline, then a serif heading. No cards. */
export default function SheetSection({ title, colors, children }: SheetSectionProps) {
  return (
    <View style={{ marginTop: 48, paddingTop: 28, borderTopWidth: 1, borderColor: colors.border }}>
      <Text style={{ fontFamily: fonts.serif, fontSize: 22, lineHeight: 28, color: colors.text, marginBottom: 8 }}>
        {title}
      </Text>
      {children}
    </View>
  );
}
