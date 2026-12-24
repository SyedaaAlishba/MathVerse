export interface LoadingIndicatorProps {
  label: string;
  compact?: boolean;
}

export function LoadingIndicator({ label, compact = false }: LoadingIndicatorProps) {
  return (
    <span
      className={`mv-loading${compact ? ' mv-loading--compact' : ''}`}
      role="status"
      aria-live="polite"
    >
      <span className="mv-loading__spinner" aria-hidden="true" />
      <span>{label}</span>
    </span>
  );
}
