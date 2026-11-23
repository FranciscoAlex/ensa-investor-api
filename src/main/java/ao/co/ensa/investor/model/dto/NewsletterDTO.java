package ao.co.ensa.investor.model.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class NewsletterDTO {
    private Long id;
    private String title;
    private String description;
    private String edition;
    private LocalDate publicationDate;
    private String documentUrl;
    private String coverImageUrl;
    private Integer year;
    private Boolean isPublished;
    private LocalDateTime createdAt;
}
