import { useId, type InputHTMLAttributes } from 'react';
import './Field.css';

interface FieldProps extends InputHTMLAttributes<HTMLInputElement> {
  label: string;
}

/** A labelled text input, the label tied to the input so clicking it focuses the field. */
export function Field({ label, ...rest }: FieldProps) {
  const id = useId();
  return (
    <div className="field">
      <label className="field__label" htmlFor={id}>
        {label}
      </label>
      <input {...rest} id={id} className="field__input" />
    </div>
  );
}
