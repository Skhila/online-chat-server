import { useId, type InputHTMLAttributes } from 'react';

type Props = { label: string; error?: string } & InputHTMLAttributes<HTMLInputElement>;

export function TextField({ label, error, ...input }: Props) {
  const id = useId();
  const errId = `${id}-err`;
  return (
    <div className="field">
      <label htmlFor={id}>{label}</label>
      <input id={id} aria-invalid={error ? true : undefined} aria-describedby={error ? errId : undefined} {...input} />
      {error && <span id={errId} className="error" role="alert">{error}</span>}
    </div>
  );
}