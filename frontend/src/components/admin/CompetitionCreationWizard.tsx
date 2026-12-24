import { useCallback, useEffect, useMemo, useState } from 'react';
import { confirmTeamImport, listAdminTeams, previewTeamImport } from '../../api/adminApi';
import { createCompetition } from '../../api/competitionApi';
import { Button } from '../ui/Button';
import { TextField } from '../ui/TextField';
import type { TeamDto } from '../../types/api';

/** Approved MathVerse round configuration. */
export const ROUND_TEMPLATES = [
  { roundNumber: 1, roundName: 'Mind Maze', durationSeconds: 900 },
  { roundNumber: 2, roundName: 'Algebra Arena', durationSeconds: 1500 },
  { roundNumber: 3, roundName: 'Number Quest', durationSeconds: 1500 },
  { roundNumber: 4, roundName: 'Data Detectives', durationSeconds: 900 },
] as const;

const STEPS = [
  'Details',
  'Teams',
  'Review & Create',
] as const;

function formatCsvErrors(errors: { rowNumber: number | null; field: string; message: string }[]): string[] {
  return (errors ?? []).map((e) =>
    `${e.rowNumber == null ? 'File' : `Row ${e.rowNumber}`}${e.field ? ` (${e.field})` : ''}: ${e.message}`);
}

export interface CompetitionCreationWizardProps {
  onCreated: (name: string, roundCount: number) => void | Promise<void>;
  onCancel?: () => void;
}

export function CompetitionCreationWizard({ onCreated, onCancel }: CompetitionCreationWizardProps) {
  const [step, setStep] = useState(0);
  const [name, setName] = useState('');

  // ---- Teams -------------------------------------------------------------
  const [existingTeams, setExistingTeams] = useState<TeamDto[]>([]);
  const [checkedExistingTeamIds, setCheckedExistingTeamIds] = useState<string[]>([]);
  const [newTeams, setNewTeams] = useState<{ teamId: string; teamName: string; teamLoginId: string }[]>([]);
  const [teamSearch, setTeamSearch] = useState('');
  const [teamImportFile, setTeamImportFile] = useState<File | null>(null);
  const [teamImportBusy, setTeamImportBusy] = useState(false);
  const [teamImportMessages, setTeamImportMessages] = useState<string[]>([]);
  const [teamsLoadError, setTeamsLoadError] = useState<string | null>(null);

  // ---- Submission ------------------------------------------------------------
  const [submitting, setSubmitting] = useState(false);
  const [submitError, setSubmitError] = useState<string | null>(null);

  const loadTeams = useCallback(async () => {
    try {
      const response = await listAdminTeams({ size: 500, status: 'ACTIVE', sort: 'teamName', sortDir: 'ASC' });
      setExistingTeams(response.content ?? []);
      setTeamsLoadError(null);
    } catch {
      setTeamsLoadError('Unable to load existing teams.');
    }
  }, []);

  useEffect(() => { void loadTeams(); }, [loadTeams]);

  // ------------------------------------------------------------------
  // Selections
  // ------------------------------------------------------------------

  const newTeamIds = useMemo(() => newTeams.map((t) => t.teamId), [newTeams]);

  const allSelectedTeamIds = useMemo(() => {
    const ids = [...checkedExistingTeamIds, ...newTeams.map((t) => t.teamId)];
    return Array.from(new Set(ids));
  }, [checkedExistingTeamIds, newTeams]);

  const selectedExistingTeams = existingTeams.filter((t) => checkedExistingTeamIds.includes(t.teamId));
  const newlyImportedTeams = newTeams;

  const filteredTeams = existingTeams.filter((t) => {
    if (newTeamIds.includes(t.teamId)) return false; // rendered separately as newly imported
    const needle = teamSearch.trim().toLowerCase();
    if (!needle) return true;
    return t.teamName.toLowerCase().includes(needle) || t.teamLoginId.toLowerCase().includes(needle);
  });

  // ------------------------------------------------------------------
  // Validation
  // ------------------------------------------------------------------
  const validationErrors = useMemo(() => {
    const errors: string[] = [];
    const trimmedName = name.trim();
    if (!trimmedName) errors.push('Competition name is required.');
    if (trimmedName.length > 150) errors.push('Competition name must be 150 characters or fewer.');

    const teamIds = allSelectedTeamIds;
    if (new Set(teamIds).size !== teamIds.length) errors.push('Duplicate team selection.');

    return errors;
  }, [name, allSelectedTeamIds]);

  function toggle(list: string[], id: string): string[] {
    return list.includes(id) ? list.filter((x) => x !== id) : [...list, id];
  }

  // ------------------------------------------------------------------
  // Imports
  // ------------------------------------------------------------------
  async function importTeams() {
    if (!teamImportFile) return;
    setTeamImportBusy(true);
    setTeamImportMessages([]);
    try {
      const preview = await previewTeamImport(teamImportFile);
      if (!preview.valid || !preview.token) {
        setTeamImportMessages(formatCsvErrors(preview.errors ?? []) || ['No teams to import.']);
        if (formatCsvErrors(preview.errors ?? []).length === 0) setTeamImportMessages(['No valid teams to import.']);
        return;
      }
      const result = await confirmTeamImport(teamImportFile, preview.token);
      const imported = result.importedTeams ?? [];
      const existingIds = new Set(existingTeams.map((t) => t.teamId));
      const newOnes = imported
        .filter((t) => !existingIds.has(t.teamId))
        .map((t) => ({ teamId: t.teamId, teamName: t.teamName, teamLoginId: t.teamLoginId }));
      setNewTeams((current) => {
        const known = new Set(current.map((t) => t.teamId));
        return [...current, ...newOnes.filter((t) => !known.has(t.teamId))];
      });
      setTeamImportMessages([`Imported ${result.importedCount} team(s); added to your selection.`]);
      setTeamImportFile(null);
      await loadTeams(); // reload master list; newly imported teams are tracked separately
    } catch (err) {
      const message = err instanceof Error ? err.message : 'Team import failed.';
      setTeamImportMessages([message]);
      // Surface per-row validation errors when the backend reports them.
      const details = (err as { details?: { rowNumber: number | null; field: string; message: string }[] }).details;
      if (Array.isArray(details)) setTeamImportMessages(formatCsvErrors(details));
    } finally {
      setTeamImportBusy(false);
    }
  }

  // ------------------------------------------------------------------
  // Step navigation
  // ------------------------------------------------------------------
  function canGoNext(): boolean {
    if (step === 0) return name.trim().length > 0 && name.trim().length <= 150;
    return true;
  }

  async function handleSubmit() {
    setSubmitting(true);
    setSubmitError(null);
    try {
      await createCompetition({
        name: name.trim(),
        teamIds: allSelectedTeamIds,
      });
      await onCreated(name.trim(), ROUND_TEMPLATES.length);
    } catch (err) {
      setSubmitError(err instanceof Error ? err.message : 'Competition creation failed.');
    } finally {
      setSubmitting(false);
    }
  }

  // ------------------------------------------------------------------
  // Render
  // ------------------------------------------------------------------
  return (
    <section className="admin-comp__create" aria-labelledby="create-competition-title">
      <div className="admin-comp__wizard-head">
        <h3 id="create-competition-title" className="admin-comp__subheading">Create new competition</h3>
        <p className="admin-comp__muted">Nothing from previous competitions is reused automatically.</p>
      </div>

      <ol className="admin-comp__progress" aria-label="Creation progress">
        {STEPS.map((label, index) => {
          const state = index < step ? 'done' : index === step ? 'current' : 'upcoming';
          return (
            <li
              key={label}
              className={`admin-comp__progress-item admin-comp__progress-item--${state}`}
              aria-current={index === step ? 'step' : undefined}
            >
              <span className="admin-comp__progress-marker" aria-hidden="true">
                {index < step ? '✓' : index + 1}
              </span>
              <span className="admin-comp__progress-label">{label}</span>
            </li>
          );
        })}
      </ol>

      {step === 0 ? (
        <div className="admin-comp__step" key="details">
          <TextField
            label="Competition name"
            name="new-competition-name"
            value={name}
            onChange={(event) => setName(event.target.value)}
            placeholder="MathVerse Cup 2"
            autoFocus
          />
        </div>
      ) : null}

      {step === 1 ? (
        <div className="admin-comp__step" key="teams">
          <div className="admin-comp__step-head">
            <h4 className="admin-comp__subheading">Teams</h4>
            <span className="admin-comp__count">{allSelectedTeamIds.length} selected</span>
          </div>
          {teamsLoadError ? <p role="alert">{teamsLoadError}</p> : null}
          <div className="admin-comp__toolbar">
            <label className="admin-comp__field">
              <span>Search teams</span>
              <input
                value={teamSearch}
                onChange={(e) => setTeamSearch(e.target.value)}
                placeholder="Team name or login"
              />
            </label>
          </div>
          <div className="admin-comp__table-wrap">
            <table className="admin-comp__table">
              <thead><tr><th scope="col">Select</th><th scope="col">Team</th><th scope="col">Login</th></tr></thead>
              <tbody>
                {filteredTeams.map((team) => (
                  <tr key={team.teamId}>
                    <td>
                      <input
                        type="checkbox"
                        aria-label={`Select team ${team.teamName}`}
                        checked={checkedExistingTeamIds.includes(team.teamId)}
                        onChange={() => setCheckedExistingTeamIds((current) => toggle(current, team.teamId))}
                      />
                    </td>
                    <td>{team.teamName}</td>
                    <td>{team.teamLoginId}</td>
                  </tr>
                ))}
                {newTeams.map((team) => (
                  <tr key={team.teamId}>
                    <td><input type="checkbox" checked readOnly aria-label={`Select team ${team.teamName}`} /></td>
                    <td>{team.teamName} <em>(newly imported)</em></td>
                    <td>{team.teamLoginId}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>

          <div className="admin-comp__import">
            <label className="admin-comp__field admin-comp__field--grow">
              <span>Import teams (CSV)</span>
              <input
                type="file"
                accept=".csv,text/csv"
                aria-label="Import teams CSV"
                onChange={(e) => setTeamImportFile(e.target.files?.[0] ?? null)}
              />
            </label>
            <Button type="button" variant="secondary" onClick={() => void importTeams()} loading={teamImportBusy} disabled={!teamImportFile}>
              Import teams
            </Button>
          </div>
          {teamImportMessages.length > 0 ? (
            <ul className="admin-comp__messages" role="status">{teamImportMessages.map((m) => <li key={m}>{m}</li>)}</ul>
          ) : null}
        </div>
      ) : null}

      {step === 2 ? (
        <div className="admin-comp__step" key="review">
          <h4 className="admin-comp__subheading">Final review</h4>
          <dl className="admin-comp__facts">
            <div><dt>Competition name</dt><dd>{name.trim() || '—'}</dd></div>
            <div><dt>Teams</dt><dd>{allSelectedTeamIds.length}</dd></div>
            <div><dt>Rounds</dt><dd>{ROUND_TEMPLATES.length} (created automatically)</dd></div>
          </dl>

          <div className="admin-comp__review-grid">
            <section className="admin-comp__review-block">
              <h5 className="admin-comp__subheading">Selected existing teams</h5>
              {selectedExistingTeams.length === 0 ? <p className="admin-comp__muted">None</p> : (
                <ul className="admin-comp__review-list">
                  {selectedExistingTeams.map((t) => <li key={t.teamId}>{t.teamName}</li>)}
                </ul>
              )}
            </section>

            <section className="admin-comp__review-block">
              <h5 className="admin-comp__subheading">Newly imported teams</h5>
              {newlyImportedTeams.length === 0 ? <p className="admin-comp__muted">None</p> : (
                <ul className="admin-comp__review-list">
                  {newlyImportedTeams.map((t) => <li key={t.teamId}>{t.teamName}</li>)}
                </ul>
              )}
            </section>

            <section className="admin-comp__review-block">
              <h5 className="admin-comp__subheading">Questions</h5>
              <p className="admin-comp__muted">
                Questions are not part of competition creation. After the competition is created, import all 36
                questions at once from the Admin Questions page using a single CSV whose round column
                (ROUND_1 to ROUND_4) assigns every question to its round automatically.
              </p>
            </section>
          </div>

          <section className="admin-comp__review-block">
            <h5 className="admin-comp__subheading">Validation</h5>
            {validationErrors.length === 0 ? <p role="status">No validation errors. Ready to create.</p> : (
              <ul className="admin-comp__validation" role="alert">
                {validationErrors.map((e) => <li key={e}>{e}</li>)}
              </ul>
            )}
            {submitError ? <p role="alert">{submitError}</p> : null}
          </section>
        </div>
      ) : null}

      <div className="admin-comp__actions admin-comp__wizard-actions">
        {onCancel ? <Button type="button" variant="secondary" onClick={onCancel} disabled={submitting}>Cancel</Button> : null}
        {step > 0 ? <Button type="button" variant="secondary" onClick={() => setStep(step - 1)} disabled={submitting}>Back</Button> : null}
        {step < STEPS.length - 1 ? (
          <Button type="button" onClick={() => setStep(step + 1)} disabled={!canGoNext() || submitting}>Next</Button>
        ) : (
          <Button type="button" onClick={() => void handleSubmit()} loading={submitting} disabled={submitting || validationErrors.length > 0}>
            Confirm &amp; create competition
          </Button>
        )}
      </div>
    </section>
  );
}
