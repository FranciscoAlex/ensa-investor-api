package ao.co.ensa.investor.model.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * Categories offered for communications (news / comunicados), in display order.
 * Editable via Control Tower. Communications store the category <em>name</em>,
 * so renaming a category (same {@code id}, new {@code name}) also renames it on
 * every communication that uses it.
 * The {@code featured} category ("Comunicado ao Mercado" by default) is shown in its
 * own colour among the category filters on /comunicados.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class CommunicationCategoriesDTO {

    private List<CategoryDTO> categories;
    private String updatedAt;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class CategoryDTO {
        /** Stable key — never changes when the name is edited. */
        private String id;
        private String name;
        private boolean featured;
    }
}
