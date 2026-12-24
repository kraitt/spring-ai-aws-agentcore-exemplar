import './Mark.css';

/**
 * The product mark: a speech bubble in a rounded square. Decorative wherever it appears -- the
 * product name always sits beside it -- so it carries no accessible name.
 *
 * `inverse` is for placing it on the navy brand panel, where the colours swap.
 */
export function Mark({ inverse = false, className }: { inverse?: boolean; className?: string }) {
  const classes = ['mark', inverse ? 'mark--inverse' : '', className ?? ''].filter(Boolean).join(' ');
  return (
    <span className={classes} aria-hidden="true">
      <svg viewBox="0 0 20 20" focusable="false">
        <path d="M3.5 6A2.5 2.5 0 0 1 6 3.5h8A2.5 2.5 0 0 1 16.5 6v5.5A2.5 2.5 0 0 1 14 14H9.2l-3.4 2.55a.5.5 0 0 1-.8-.4V14A2.5 2.5 0 0 1 3.5 11.5z" />
        <circle className="mark__dot" cx="7.25" cy="8.75" r="1" />
        <circle className="mark__dot" cx="10" cy="8.75" r="1" />
        <circle className="mark__dot" cx="12.75" cy="8.75" r="1" />
      </svg>
    </span>
  );
}
