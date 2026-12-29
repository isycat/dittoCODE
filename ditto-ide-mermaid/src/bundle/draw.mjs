/*
 * What dittoCODE calls of Mermaid: a diagram's text to its picture, in the colours of the code theme it is shown in, laid
 * out as GitHub sets Mermaid (its viewer's initialize call, read 2026-12-22).
 */
import { createMermaid } from 'mermaid';
import trebuchet from 'mermaid/fonts/trebuchet-ms.json';
import verdana from 'mermaid/fonts/verdana.json';

const channels = (colour) => [1, 3, 5].map((at) => parseInt(colour.slice(at, at + 2), 16));

/** [colour] thinned to [share] over [page], both `#rrggbb`. */
const over = (page, colour, share) => {
  const under = channels(page);
  return `#${channels(colour).map((value, at) => Math.round(under[at] + (value - under[at]) * share).toString(16).padStart(2, '0')).join('')}`;
};

/**
 * Mermaid's own colours, all from a code theme's: boxes just off the page with a thin line round them, quieter groups,
 * edges between line and text, and [accents] where a diagram tells its parts apart by colour.
 */
function colours({ background, foreground, accents, error }) {
  const thin = (share) => over(background, foreground, share);
  const box = thin(0.07);
  const line = thin(0.3);
  const group = thin(0.03);
  const edge = thin(0.65);
  const tinted = (colour, share = 0.26) => over(background, colour, share);
  const text = (...names) => Object.fromEntries(names.map((name) => [name, foreground]));
  const lined = (...names) => Object.fromEntries(names.map((name) => [name, line]));
  const each = (name, colour, count, from = 0) => Object.fromEntries(Array.from({ length: count }, (_, at) => [name + (at + from), colour(accents[at % accents.length])]));
  return {
    background,
    primaryColor: box,
    secondaryColor: thin(0.1),
    tertiaryColor: group,
    ...text(
      'primaryTextColor', 'secondaryTextColor', 'tertiaryTextColor', 'textColor', 'nodeTextColor', 'titleColor', 'headingTextColor', 'seriesTextColor',
      'scaleLabelColor', 'calloutTextColor', 'canvasTextColor', 'badgeTextColor', 'lineTextColor', 'linkInkColor', 'noteTextColor', 'errorTextColor',
      'taskTextColor', 'taskTextDarkColor', 'taskTextLightColor', 'taskTextOutsideColor', 'critTextColor',
    ),
    ...lined(
      'primaryBorderColor', 'secondaryBorderColor', 'tertiaryBorderColor', 'nodeBorder', 'border1', 'border2', 'actorBorder', 'softBorder', 'frameBorder',
      'mutedBorder', 'calloutBorder', 'guideLineColor', 'doneTaskBorderColor', 'gridColor', 'vertLineColor', 'pieOuterStrokeColor',
    ),
    clusterBorder: thin(0.2),
    mainBkg: box,
    actorBkg: box,
    calloutBkg: box,
    rowBkg: box,
    canvasItemBkg: box,
    canvasNodeBkg: box,
    rowOdd: box,
    clusterBkg: group,
    nestedBkg: group,
    rowAltBkg: group,
    canvasItemBkg3: group,
    rowEven: group,
    badgeBkg: thin(0.12),
    mutedBkg: thin(0.1),
    embedBkg: background,
    canvasBkg: background,
    edgeLabelBackground: background,
    linkLabelBkg: background,
    erMarkerFill: background,
    pieStrokeColor: background,
    pieOpacity: 1,
    lineColor: edge,
    arrowheadColor: edge,
    defaultLinkColor: edge,
    canvasLineColor: edge,
    noteBkgColor: tinted(accents[3], 0.14),
    noteBorderColor: tinted(accents[3], 0.4),
    errorBkgColor: tinted(error, 0.16),
    sectionBkgColor: box,
    sectionBkgColor2: box,
    altSectionBkgColor: background,
    taskBkgColor: tinted(accents[1]),
    taskBorderColor: accents[1],
    activeTaskBkgColor: tinted(accents[0]),
    activeTaskBorderColor: accents[0],
    doneTaskBkgColor: thin(0.12),
    critBkgColor: tinted(error),
    critBorderColor: error,
    todayLineColor: error,
    excludeBkgColor: group,
    dropShadow: 'none',
    useGradient: false,
    ...each('cScale', (colour) => tinted(colour), 12),
    ...each('cScaleInv', (colour) => colour, 12),
    ...each('cScalePeer', (colour) => colour, 12),
    ...each('cScaleLabel', () => foreground, 12),
    ...each('git', (colour) => colour, 8),
    ...each('gitInv', () => background, 8),
    ...each('gitBranchLabel', () => background, 8),
    ...each('pie', (colour) => tinted(colour, 0.5), 12, 1),
    ...each('fillType', (colour) => tinted(colour), 8),
    ...each('venn', (colour) => tinted(colour), 8, 1),
    packet: { blockFillColor: box, blockStrokeColor: line, ...text('labelColor', 'titleColor', 'startByteColor', 'endByteColor') },
    radar: { graticuleColor: edge, graticuleOpacity: 0.06, axisColor: line, curveOpacity: 0.7 },
    xyChart: { backgroundColor: background, plotColorPalette: accents.map((colour) => tinted(colour, 0.7)) },
  };
}

/**
 * [svg] with a flowchart's plain boxes rounded: a `[box]` a little, a `(box)` twice as much, so the two still tell apart.
 * Mermaid has no setting for it: it draws the first square and the second with 5. Shapes with lines of their own stay.
 */
const rounded = (svg) => svg.includes('aria-roledescription="flowchart"')
  ? svg.replaceAll(/(<g class="node [^>]*>(?:<a [^>]*>)?<rect )([^>]*)(?=\/><(?:text|\/g|\/a))/g, (whole, start, box) => {
    const radius = /\brx="([^"]*)"/.exec(box)?.[1];
    if (radius === undefined) return `${start}rx="8" ${box}`;
    return radius === '5' ? start + box.replace('rx="5"', 'rx="16"') : whole;
  })
  : svg;

let engine = null;
let made = null;

/** The engine that draws in [look] and in the font [family]: kept while they stay, with what it read of a text for the next edit of it. */
function engineFor(look, family) {
  const key = JSON.stringify([look, family]);
  if (key !== made) {
    engine = createMermaid();
    engine.initialize({
      startOnLoad: false,
      securityLevel: 'strict',
      deterministic: true,
      fontFamily: family,
      fontTables: [trebuchet, verdana],
      output: { cssVariables: false },
      flowchart: { diagramPadding: 48, curve: 'basis' },
      gantt: { useWidth: 1200 },
      journey: { actorColours: look.accents },
      pie: { useWidth: 1200 },
      sequence: { diagramMarginY: 40 },
      theme: 'base',
      darkMode: look.dark,
      themeVariables: colours(look),
    });
    made = key;
  }
  return engine;
}

/** Given `{ text, look: { dark, background, foreground, accents, error }, family }` as JSON, its colours `#rrggbb`: `{ svg, width, height }`, or `{ error, line, column }` where the text is no diagram. */
globalThis.draw = async (given) => {
  const { text, look, family } = JSON.parse(given);
  try {
    const { svg, width, height } = await engineFor(look, family).render('diagram', text);
    return JSON.stringify({ svg: rounded(svg), width, height });
  } catch (error) {
    if (error?.code === undefined) throw error;
    return JSON.stringify({ error: error.shortMessage ?? String(error.message), line: error.line, column: error.column });
  }
};
