package dev.booking.sports.court.domain.model;

import dev.booking.sports.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import java.util.UUID;

import dev.booking.sports.court.domain.enums.SportStatus;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "sports")
@Getter
@Setter
@NoArgsConstructor
public class Sport extends BaseEntity {

    @Column(nullable = false, unique = true, length = 30)
    private String code;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(length = 255)
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 8)
    private SportStatus status = SportStatus.ACTIVE;

    @Column(name = "image_upload_id")
    private UUID imageUploadId;
}