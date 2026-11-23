package ao.co.ensa.investor.repository;

import ao.co.ensa.investor.model.entity.Newsletter;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface NewsletterRepository extends JpaRepository<Newsletter, Long> {
    List<Newsletter> findAllByIsPublishedTrueOrderByYearDescPublicationDateDesc();
    List<Newsletter> findAllByOrderByYearDescPublicationDateDesc();
}
