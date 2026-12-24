package com.mathverse.round;

import com.mathverse.question.Question;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.Instant;
import java.util.UUID;

/**
 * Assignment of an independent (shared) MAIN question to a specific round of a
 * specific competition. Question master records are never owned by a round;
 * only this assignment is competition-specific.
 */
@Entity
@Table(
        name = "round_questions",
        uniqueConstraints = @UniqueConstraint(
                name = "uq_round_questions_round_question",
                columnNames = {"round_id", "question_id"}
        )
)
public class RoundQuestion {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "round_id", nullable = false)
    private Round round;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "question_id", nullable = false)
    private Question question;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected RoundQuestion() {
    }

    public RoundQuestion(Round round, Question question, Instant createdAt) {
        this.round = round;
        this.question = question;
        this.createdAt = createdAt;
    }

    public UUID getId() {
        return id;
    }

    public Round getRound() {
        return round;
    }

    public Question getQuestion() {
        return question;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
