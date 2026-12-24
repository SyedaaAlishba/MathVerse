package com.mathverse.question;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface QuestionImageRepository extends JpaRepository<QuestionImage, UUID> {
}
