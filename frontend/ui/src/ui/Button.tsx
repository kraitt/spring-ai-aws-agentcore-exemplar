import type { ButtonHTMLAttributes } from 'react';
import './Button.css';

interface ButtonProps extends ButtonHTMLAttributes<HTMLButtonElement> {
  variant?: 'primary' | 'quiet';
  size?: 'default' | 'small';
}

/**
 * The one button in the system. `primary` is a filled accent block for the main action on its
 * screen; `quiet` is an outlined button for everything else. `small` is for toolbars, where a
 * row of full-size buttons would out-weigh the content they act on.
 *
 * A quiet button given `aria-pressed` is a toggle, and shows its pressed state.
 */
export function Button({ variant = 'primary', size = 'default', className, ...rest }: ButtonProps) {
  const classes = ['button', `button--${variant}`, size === 'small' ? 'button--small' : '', className ?? '']
    .filter(Boolean)
    .join(' ');
  return <button {...rest} className={classes} />;
}
