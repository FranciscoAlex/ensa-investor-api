package ao.co.ensa.investor.model.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Configuration for the "Plataforma de Gestão da AG" submenu under Assembleia Geral.
 * When {@code url} is blank the frontend shows its not-found page instead of navigating.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class AgPlatformDTO {

    private String label;
    private String url;
    private boolean visible;
    private String updatedAt;
}
