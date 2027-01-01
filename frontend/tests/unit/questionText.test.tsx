import { render } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { QuestionText, parseQuestionText } from '../../src/components/common/QuestionText';

describe('QuestionText', () => {
  it('typesets inline expressions from the CSV/Excel example', () => {
    const { container } = render(
      <QuestionText text="If $f(x)=2x^2-3x+1$, find $f(-2)$." />,
    );

    const renderedMath = container.querySelectorAll('.katex');
    expect(renderedMath).toHaveLength(2);
    expect(container.querySelector('.question-text__math--inline')).toBeInTheDocument();
    expect(container.textContent).toContain('If ');
    expect(container.textContent).toContain(', find ');
    expect(container.textContent).toContain('.');
    expect(container.querySelector('.question-text__math--inline')?.textContent).toContain('f(x)');
  });

  it('typesets exponents, fractions, roots, symbols and equations', () => {
    const { container } = render(
      <QuestionText text={'Evaluate $\\frac{\\sqrt{x^2+1}}{2} \\le \\alpha$'} />,
    );

    const math = container.querySelector('.question-text__math--inline');
    expect(math?.querySelector('.katex')).not.toBeNull();
    expect(math?.querySelector('mfrac')).not.toBeNull();
    expect(math?.querySelector('msqrt')).not.toBeNull();
    expect(math?.querySelector('msup')).not.toBeNull();
    expect(math?.querySelector('mo')).not.toBeNull();
    expect(math?.textContent).toContain('α');
  });

  it('preserves plain-text questions, punctuation and line breaks', () => {
    const text = 'Line one: what is 2 + 2?\nLine two, with (punctuation)!';
    const { container } = render(<QuestionText text={text} />);

    expect(container.querySelector('.katex')).not.toBeInTheDocument();
    expect(container.querySelector('.question-text__plain')?.textContent).toBe(text);
    expect(container.textContent).toBe(text);
  });

  it('preserves mixed text and multiple inline/display math expressions', () => {
    const { container } = render(
      <QuestionText text={'Before $a+b$ middle.\n$$c = \\frac{1}{2}$$After $d$.'} />,
    );

    expect(container.querySelectorAll('.question-text__math--inline')).toHaveLength(2);
    expect(container.querySelectorAll('.question-text__math--display')).toHaveLength(1);
    expect(container.querySelector('.katex-display')).toBeInTheDocument();
    expect(container.textContent).toContain('Before ');
    expect(container.textContent).toContain(' middle.\n');
    expect(container.textContent).toContain('After ');
  });

  it('renders multiline display expressions', () => {
    const expression = '$$\n\\begin{aligned}\na &= b + c \\\\\nd &= \\sqrt{e}\n\\end{aligned}\n$$';
    const { container } = render(<QuestionText text={expression} />);

    expect(container.querySelector('.question-text__math--display')).toBeInTheDocument();
    expect(container.querySelector('.katex-display')).not.toBeNull();
    expect(container.querySelector('mtable')).not.toBeNull();
    expect(container.querySelector('msqrt')).not.toBeNull();
  });

  it('falls back to readable raw text when LaTeX is invalid', () => {
    const text = 'Broken $\\frac{1}{$ expression and $$\\notacommand{x}$$ end.';
    const { container } = render(<QuestionText text={text} />);

    expect(container.querySelector('.katex')).not.toBeInTheDocument();
    const fallbacks = container.querySelectorAll('.question-text__fallback');
    expect(fallbacks).toHaveLength(2);
    expect(fallbacks[0].textContent).toBe('$\\frac{1}{$');
    expect(fallbacks[1].textContent).toBe('$$\\notacommand{x}$$');
    expect(container.textContent).toContain('Broken ');
    expect(container.textContent).toContain(' expression and ');
    expect(container.textContent).toContain(' end.');
  });

  it('keeps unmatched delimiters and escaped dollar signs as literal text', () => {
    const text = 'Cost is \\$5 and this $ is unmatched.';
    const segments = parseQuestionText(text);
    expect(segments).toEqual([{ type: 'text', value: text }]);

    const { container } = render(<QuestionText text={text} />);
    expect(container.querySelector('.katex')).not.toBeInTheDocument();
    expect(container.textContent).toBe('Cost is $5 and this $ is unmatched.');
  });

  it('renders $...$ inline math (regression)', () => {
    const { container } = render(
      <QuestionText text="$x+1$" />,
    );
    const math = container.querySelector('.question-text__math--inline');
    expect(math).toBeInTheDocument();
    expect(math?.textContent).toContain('x');
  });

  it('renders \\(...\\) inline math', () => {
    const { container } = render(
      <QuestionText text={'\\(x,y,z\\)'} />,
    );
    const math = container.querySelector('.question-text__math--inline');
    expect(math).toBeInTheDocument();
    expect(math?.textContent).toContain('x');
    expect(math?.textContent).toContain('y');
    expect(math?.textContent).toContain('z');
  });

  it('renders \\(...\\] display math', () => {
    const { container } = render(
      <QuestionText text={'\\[x+y=z\\]'} />,
    );
    const math = container.querySelector('.question-text__math--display');
    expect(math).toBeInTheDocument();
    expect(math?.textContent).toContain('x+y=z');
  });

  it('renders mixed text and multiple math expressions with all delimiter types', () => {
    const { container } = render(
      <QuestionText text={'Before \\(a\\) middle.\n\\[c = \\frac{1}{2}\\] After $d$.'} />,
    );

    const inlineMath = container.querySelectorAll('.question-text__math--inline');
    expect(inlineMath).toHaveLength(2);
    const displayMath = container.querySelectorAll('.question-text__math--display');
    expect(displayMath).toHaveLength(1);
    expect(container.querySelector('.katex-display')).toBeInTheDocument();
    expect(container.textContent).toContain('Before ');
    expect(container.textContent).toContain(' middle');
    expect(container.textContent).toContain(' After ');
  });

  it('falls back to raw text when \\(...\\) or \\[...\\] math is invalid', () => {
    const text = '\\(\\notacommand{x}\\) and \\[\\notacommand{y}\\] end.';
    const { container } = render(<QuestionText text={text} />);
    const fallbacks = container.querySelectorAll('.question-text__fallback');
    expect(fallbacks).toHaveLength(2);
    expect(container.textContent).toContain('and');
    expect(container.textContent).toContain(' end.');
  });

  it('keeps unmatched \\(...\\) and \\[...\\] delimiters as literal text', () => {
    const text = '\\(unmatched and \\[also unmatched';
    const segments = parseQuestionText(text);
    expect(segments.some((s) => s.type === 'text')).toBe(true);

    const { container } = render(<QuestionText text={text} />);
    expect(container.querySelector('.katex')).not.toBeInTheDocument();
    expect(container.textContent).toBe('\\(unmatched and \\[also unmatched');
  });

  it('keeps unmatched \\( delimiters as literal text (no closing delimiter)', () => {
    const { container } = render(
      <QuestionText text={'Cost is \\(5 and \\(5'} />,
    );
    expect(container.querySelector('.katex')).not.toBeInTheDocument();
    expect(container.textContent).toBe('Cost is \\(5 and \\(5');
  });

  it('preserves existing $...$ and $$...$$ behavior (regression test)', () => {
    const { container } = render(
      <QuestionText text={'If $f(x)=2x^2-3x+1$, find $f(-2)$.\n\\(\\frac{x}{y}\\) and $$\\frac{a}{b}$$'} />,
    );

    const inlineMath = container.querySelectorAll('.question-text__math--inline');
    expect(inlineMath).toHaveLength(3);
    const displayMath = container.querySelectorAll('.question-text__math--display');
    expect(displayMath).toHaveLength(1);
    expect(container.querySelector('.katex-display')).toBeInTheDocument();
    expect(container.textContent).toContain('If ');
    expect(container.textContent).toContain('f(x)');
    expect(container.textContent).toContain('\\frac{x}{y}');
    expect(container.textContent).toContain('\\frac{a}{b}');
  });
});
