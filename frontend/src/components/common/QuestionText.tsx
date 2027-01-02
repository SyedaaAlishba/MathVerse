import { useMemo, type ReactNode } from 'react';
import katex from 'katex';
import 'katex/dist/katex.min.css';
import '../../styles/questionText.css';

export type QuestionTextSegment =
  | { type: 'text'; value: string }
  | { type: 'math'; value: string; raw: string; display: boolean };

/**
 * Splits question content into plain-text and math segments.
 * Supported delimiters are:
 *   Inline:  $...$  and  \(...\)
 *   Display: $$...$$ and  \[...\]
 * Escaped dollar signs (`\$`) and backslashes (`\\`) remain plain text.
 * Unmatched delimiters remain plain text.
 */
export function parseQuestionText(input: string): QuestionTextSegment[] {
  if (!input) return [];

  const segments: QuestionTextSegment[] = [];
  let textStart = 0;
  let index = 0;

  const pushText = (end: number) => {
    if (end <= textStart) return;
    segments.push({ type: 'text', value: input.slice(textStart, end) });
  };

  while (index < input.length) {
    const char = input[index];

    // Handle escaped characters: \$ and \\ remain literal text.
    if (char === '\\') {
      if (index + 1 < input.length) {
        const next = input[index + 1];
        if (next === '$' || next === '\\') {
          index += 2;
          continue;
        }
      }
    }

    // Check for $$...$$ display math (highest priority)
    if (char === '$' && input[index + 1] === '$') {
      const close = findClosingDelimiter(input, index + 2, true);
      if (close !== -1) {
        pushText(index);
        const raw = input.slice(index, close + 2);
        segments.push({
          type: 'math',
          value: input.slice(index + 2, close),
          raw,
          display: true,
        });
        index = close + 2;
        textStart = index;
        continue;
      }
      index += 2;
      continue;
    }

    // Check for \(...\) inline math
    if (char === '\\' && input[index + 1] === '(') {
      const close = findClosingParenDelimiter(input, index + 2);
      if (close !== -1) {
        pushText(index);
        segments.push({
          type: 'math',
          value: input.slice(index + 2, close),
          raw: input.slice(index, close + 2),
          display: false,
        });
        index = close + 2;
        textStart = index;
        continue;
      }
      // No matching \) delimiter: keep the opening marker as literal text.
      index += 2;
      continue;
    }

    // Check for \[...\] display math
    if (char === '\\' && input[index + 1] === '[') {
      const close = findClosingBracketDelimiter(input, index + 2);
      if (close !== -1) {
        pushText(index);
        segments.push({
          type: 'math',
          value: input.slice(index + 2, close),
          raw: input.slice(index, close + 2),
          display: true,
        });
        index = close + 2;
        textStart = index;
        continue;
      }
      // No matching \] delimiter: keep the opening marker as literal text.
      index += 2;
      continue;
    }

    // Check for $...$ inline math
    if (char === '$') {
      const close = findClosingDelimiter(input, index + 1, false);
      if (close !== -1) {
        pushText(index);
        const raw = input.slice(index, close + 1);
        segments.push({
          type: 'math',
          value: input.slice(index + 1, close),
          raw,
          display: false,
        });
        index = close + 1;
        textStart = index;
        continue;
      }
      index += 1;
      continue;
    }

    index += 1;
  }

  pushText(input.length);
  return segments;
}

function findClosingDelimiter(input: string, from: number, display: boolean): number {
  for (let index = from; index < input.length; index += 1) {
    if (input[index] === '\\') {
      // Skip escaped characters (including \\) so only unescaped delimiters close math.
      index += 1;
      continue;
    }
    if (input[index] !== '$') continue;

    if (display) {
      if (input[index + 1] === '$') return index;
    } else if (input[index + 1] !== '$') {
      return index;
    } else {
      // A `$$` pair is not an inline closing delimiter.
      index += 1;
    }
  }
  return -1;
}

function findClosingParenDelimiter(input: string, from: number): number {
  for (let index = from; index < input.length - 1; index += 1) {
    if (input[index] === '\\' && input[index + 1] === ')') {
      return index;
    }
  }
  return -1;
}

function findClosingBracketDelimiter(input: string, from: number): number {
  for (let index = from; index < input.length - 1; index += 1) {
    if (input[index] === '\\' && input[index + 1] === ']') {
      return index;
    }
  }
  return -1;
}

function decodeEscapedDollars(value: string): string {
  return value.replace(/\\\$/g, '$');
}

function renderMathHtml(value: string, display: boolean): string | null {
  if (value.trim() === '') return null;
  try {
    return katex.renderToString(value, {
      displayMode: display,
      throwOnError: true,
      strict: 'ignore',
      trust: false,
      output: 'htmlAndMathml',
    });
  } catch {
    return null;
  }
}

export function QuestionText({
  text,
  className,
}: {
  text: string | null | undefined;
  className?: string;
}) {
  const content = typeof text === 'string' ? text : '';
  const segments = useMemo(() => parseQuestionText(content), [content]);

  const rendered: ReactNode[] = segments.map((segment, index) => {
    if (segment.type === 'text') {
      return (
        <span key={`text-${index}`} className="question-text__plain">
          {decodeEscapedDollars(segment.value)}
        </span>
      );
    }

    const mathHtml = renderMathHtml(segment.value, segment.display);
    const modeClass = segment.display
      ? 'question-text__math question-text__math--display'
      : 'question-text__math question-text__math--inline';

    if (mathHtml === null) {
      return (
        <span key={`fallback-${index}`} className="question-text__fallback">
          {segment.raw}
        </span>
      );
    }

    return (
      <span
        key={`math-${index}`}
        className={modeClass}
        data-display={segment.display ? 'true' : 'false'}
        dangerouslySetInnerHTML={{ __html: mathHtml }}
      />
    );
  });

  return (
    <span className={className ? `question-text ${className}` : 'question-text'}>
      {rendered}
    </span>
  );
}
