/*
 * What dittoCODE calls of Mermaid: a diagram's text to its picture, as GitHub sets Mermaid (its viewer's initialize call,
 * read 2026-12-22, with Mermaid 12.3.0) and as that version's `default` and `dark` themes look, which this one calls
 * `classic` and `classic-dark` and draws without their shadows, gradient and arrowheads.
 */
import { createMermaid } from 'mermaid';
import trebuchet from 'mermaid/fonts/trebuchet-ms.json';
import verdana from 'mermaid/fonts/verdana.json';

const shared = {
  arrowheadGap: 4,
  arrowheadLength: 10.5,
  arrowheadWidth: 12.78,
  circleArrowheadSize: 14,
  circleArrowheadGap: 3.15,
  crossArrowheadSize: 10.4,
  crossArrowheadGap: 2.96,
  crossArrowheadStrokeWidth: 2,
  dropShadow: 'drop-shadow(1px 2px 2px rgb(185 185 185 / 1))',
};

const light = { theme: 'classic', themeVariables: { ...shared, edgeLabelBackground: 'rgb(232 232 232 / 0.8)' } };
const dark = {
  theme: 'classic-dark',
  themeVariables: { ...shared, edgeLabelBackground: '#585858', useGradient: true, gradientStart: '#cccccc', gradientStop: '#2f2f2f' },
};

const engines = new Map();

/** The engine that draws in [mode] and in the font [family]: each keeps what it read of a text, for the next edit of it. */
function engine(mode, family) {
  const key = mode + family;
  let mermaid = engines.get(key);
  if (!mermaid) {
    mermaid = createMermaid();
    mermaid.initialize({
      startOnLoad: false,
      securityLevel: 'strict',
      deterministic: true,
      fontFamily: family,
      fontTables: [trebuchet, verdana],
      output: { cssVariables: false },
      flowchart: { diagramPadding: 48 },
      gantt: { useWidth: 1200 },
      pie: { useWidth: 1200 },
      sequence: { diagramMarginY: 40 },
      ...(mode === 'dark' ? dark : light),
    });
    engines.set(key, mermaid);
  }
  return mermaid;
}

/** Given `{ text, dark, family }` as JSON: `{ svg, width, height }`, or `{ error, line, column }` where the text is no diagram. */
globalThis.draw = async (given) => {
  const { text, dark, family } = JSON.parse(given);
  try {
    const { svg, width, height } = await engine(dark ? 'dark' : 'light', family).render('diagram', text);
    return JSON.stringify({ svg, width, height });
  } catch (error) {
    if (error?.code === undefined) throw error;
    return JSON.stringify({ error: error.shortMessage ?? String(error.message), line: error.line, column: error.column });
  }
};
