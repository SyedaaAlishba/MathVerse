import { useId, type InputHTMLAttributes, type ReactNode } from 'react';

export interface TextFieldProps extends Omit<InputHTMLAttributes<HTMLInputElement>, 'id'> {
  id?: string;
  label: string;
  error?: string;
  helperText?: string;
  trailingAction?: ReactNode;
}

export function TextField({
  id,
  label,
  error,
  helperText,
  trailingAction,
  className = '',
  ...inputProps
}: TextFieldProps) {
  const generatedId = useId();
  const inputId = id ?? generatedId;
  const errorId = `${inputId}-error`;
  const helperId = `${inputId}-help`;
  const describedBy = [error ? errorId : '', helperText ? helperId : ''].filter(Boolean).join(' ') || undefined;

  return (
    <div className="mv-input-wrap">
      <div className="login-password-row">
        <label className="mv-input-label" htmlFor={inputId}>{label}</label>
        {trailingAction}
      </div>
      <input
        {...inputProps}
        id={inputId}
        className={['mv-input', className].filter(Boolean).join(' ')}
        aria-invalid={error ? true : inputProps['aria-invalid']}
        aria-describedby={describedBy}
      />
      {error && <p className="mv-field-message mv-field-message--error" id={errorId}>{error}</p>}
      {helperText && !error && <p className="mv-field-message" id={helperId}>{helperText}</p>}
    </div>
  );
}
