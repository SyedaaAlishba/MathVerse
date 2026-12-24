package com.mathverse.qualification;

/**
 * Source of qualification finalization.
 * <ul>
 *   <li>{@code ADMIN} — qualification finalized by an authorized ACTIVE Admin via
 *       {@link com.mathverse.qualification.QualificationService#qualifyRound(UUID, AdminUser)}.
 *       {@link Qualification#verifiedBy} is the acting admin and is non-null.</li>
 *   <li>{@code SYSTEM} — qualification finalized automatically by the scheduled round-close
 *       flow ({@link com.mathverse.round.RoundService#finalizeResultsAutomatically} via
 *       {@link com.mathverse.qualification.QualificationService#qualifyRoundAutomatically(UUID)}).
 *       {@link Qualification#verifiedBy} is null — no admin acted as verifier.</li>
 * </ul>
 */
public enum FinalizationSource {
    ADMIN,
    SYSTEM
}
