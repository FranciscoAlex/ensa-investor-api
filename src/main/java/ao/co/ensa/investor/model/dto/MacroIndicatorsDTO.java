package ao.co.ensa.investor.model.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * Macroeconomic indicators section shown on the home page
 * (PIB, Inflação, Taxa de Juro, Taxa de Câmbio, etc.).
 * Editable via Control Tower; the list is open-ended so new
 * indicators can be added at any time.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MacroIndicatorsDTO {

    private String eyebrow;
    private String title;
    private String subtitle;
    private String source;
    private String updatedAt;
    private List<MacroIndicatorItemDTO> indicators;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class MacroIndicatorItemDTO {
        private String id;
        private String label;
        private String value;
        private String unit;
        private String change;
        /** "up" | "down" | "neutral" */
        private String trend;
        private String period;
        /** "pib" | "inflacao" | "juro" | "cambio" | "default" */
        private String iconKey;
        private String accentColor;
        private Boolean active;
    }
}
