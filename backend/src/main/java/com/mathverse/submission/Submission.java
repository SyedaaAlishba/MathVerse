package com.mathverse.submission;

import com.mathverse.question.Question;
import com.mathverse.question.QuestionOption;
import com.mathverse.round.Round;
import com.mathverse.superover.TieBreakQuestion;
import com.mathverse.team.Team;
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
import org.hibernate.annotations.Immutable;

import java.time.Instant;
import java.util.UUID;

@Entity
@Immutable
@Table(
        name = "submissions",
        uniqueConstraints = {
                @UniqueConstraint(
                        name = "uq_submissions_team_question_competition",
                        columnNames = {"team_id", "question_id", "competition_id"}
                ),
                @UniqueConstraint(
                        name = "uq_submissions_id_team_round",
                        columnNames = {"id", "team_id", "round_id"}
                )
        }
)
public class Submission {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "team_id", nullable = false, updatable = false)
    private Team team;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "question_id", nullable = false, updatable = false)
    private Question question;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "selected_option_id", nullable = false, updatable = false)
    private QuestionOption selectedOption;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "round_id", updatable = false)
    private Round round;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "tie_break_question_id", updatable = false)
    private TieBreakQuestion tieBreakQuestion;

    @Column(name = "submitted_at", nullable = false, updatable = false)
    private Instant submittedAt;

    @Column(name = "is_correct", nullable = false, updatable = false)
    private Boolean isCorrect;

    @Column(name = "points_awarded", nullable = false, updatable = false)
    private Integer pointsAwarded;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** Competition this submission belongs to; enables per-competition isolation. */
    @Column(name = "competition_id", nullable = false, updatable = false)
    private UUID competitionId;

    protected Submission() {
    }

    public Submission(
            Team team,
            Question question,
            QuestionOption selectedOption,
            Round round,
            TieBreakQuestion tieBreakQuestion,
            Instant submittedAt,
            Boolean isCorrect,
            Integer pointsAwarded,
            Instant createdAt
    ) {
        this(team, question, selectedOption, round, tieBreakQuestion, submittedAt, isCorrect, pointsAwarded, createdAt,
                null);
    }

    public Submission(
            Team team,
            Question question,
            QuestionOption selectedOption,
            Round round,
            TieBreakQuestion tieBreakQuestion,
            Instant submittedAt,
            Boolean isCorrect,
            Integer pointsAwarded,
            Instant createdAt,
            UUID competitionId
    ) {
        this.team = team;
        this.question = question;
        this.selectedOption = selectedOption;
        this.round = round;
        this.tieBreakQuestion = tieBreakQuestion;
        this.submittedAt = submittedAt;
        this.isCorrect = isCorrect;
        this.pointsAwarded = pointsAwarded;
        this.createdAt = createdAt;
        this.competitionId = competitionId;
    }

    public UUID getId() {
        return id;
    }

    public Team getTeam() {
        return team;
    }

    public Question getQuestion() {
        return question;
    }

    public QuestionOption getSelectedOption() {
        return selectedOption;
    }

    public Round getRound() {
        return round;
    }

    public TieBreakQuestion getTieBreakQuestion() {
        return tieBreakQuestion;
    }

    public Instant getSubmittedAt() {
        return submittedAt;
    }

    public Boolean getIsCorrect() {
        return isCorrect;
    }

    public Integer getPointsAwarded() {
        return pointsAwarded;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public UUID getCompetitionId() {
        return competitionId;
    }
}
