package dev.omatheusmesmo.vintelli.tui;

import dev.tamboui.style.Color;
import dev.tamboui.style.Color.Rgb;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;

class ThemeHintContrastTest {

    private static final double AA_NORMAL_TEXT = 4.5;
    private static final List<String> THEMES = List.of("darcula", "dark");

    @Test
    void theSoftRoleMeetsAaNormalTextOnThePanelInEveryShippedTheme() {
        for (String theme : THEMES) {
            Map<String, String> variables = new ShellThemes(theme, (Path) null).variablesOf(theme);

            double ratio = contrast(variables.get("soft"), variables.get("panel"));

            assertTrue(ratio >= AA_NORMAL_TEXT,
                    "the hint role of '" + theme + "' measures " + ratio + ":1 on the panel, below 4.5:1");
        }
    }

    private static double contrast(String foreground, String background) {
        double first = luminance(foreground);
        double second = luminance(background);
        return (Math.max(first, second) + 0.05) / (Math.min(first, second) + 0.05);
    }

    private static double luminance(String hex) {
        Rgb rgb = Color.hex(hex).toRgb();
        return 0.2126 * linear(rgb.r()) + 0.7152 * linear(rgb.g()) + 0.0722 * linear(rgb.b());
    }

    private static double linear(int channel) {
        double value = channel / 255.0;
        return value <= 0.03928 ? value / 12.92 : Math.pow((value + 0.055) / 1.055, 2.4);
    }
}
