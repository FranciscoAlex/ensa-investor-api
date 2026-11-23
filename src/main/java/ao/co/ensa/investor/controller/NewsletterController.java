package ao.co.ensa.investor.controller;

import ao.co.ensa.investor.model.dto.NewsletterDTO;
import ao.co.ensa.investor.service.InvestorContentService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

@RestController
@RequestMapping("/api/v1/investor-content/newsletters")
@RequiredArgsConstructor
@CrossOrigin(origins = "*", maxAge = 3600)
public class NewsletterController {

    private final InvestorContentService service;

    @GetMapping
    public ResponseEntity<List<NewsletterDTO>> getAll(
            @RequestParam(name = "all", defaultValue = "false") boolean includeAll) {
        return ResponseEntity.ok(includeAll ? service.getAllNewsletters() : service.getNewsletters());
    }

    @GetMapping("/{id}")
    public ResponseEntity<NewsletterDTO> getById(@PathVariable Long id) {
        return ResponseEntity.ok(service.getNewsletterById(id));
    }

    @PostMapping
    public ResponseEntity<NewsletterDTO> create(@RequestBody NewsletterDTO dto) {
        return new ResponseEntity<>(service.createNewsletter(dto), HttpStatus.CREATED);
    }

    @PutMapping("/{id}")
    public ResponseEntity<NewsletterDTO> update(@PathVariable Long id, @RequestBody NewsletterDTO dto) {
        return ResponseEntity.ok(service.updateNewsletter(id, dto));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        service.deleteNewsletter(id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/file")
    public ResponseEntity<NewsletterDTO> uploadFile(@PathVariable Long id, @RequestParam("file") MultipartFile file) {
        String url = service.uploadNewsletterFile(file, id);
        NewsletterDTO dto = new NewsletterDTO();
        dto.setDocumentUrl(url);
        return ResponseEntity.ok(service.updateNewsletter(id, dto));
    }
}
