import type { HTMLAttributes, ReactNode } from 'react';

export interface CardProps extends HTMLAttributes<HTMLElement> {
  children: ReactNode;
  as?: 'article' | 'section' | 'div';
}

export function Card({ as = 'section', className = '', children, ...props }: CardProps) {
  const classes = ['mv-card', className].filter(Boolean).join(' ');
  const Component = as;
  return <Component {...props} className={classes}>{children}</Component>;
}
