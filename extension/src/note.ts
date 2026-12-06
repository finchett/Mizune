// The note the toolbar button's click gets, for the background to put at the top of the tab's
// page (background.ts, say()): the page may have nothing else of Mizune's in it.
import { startNote } from './content/start-note';

(globalThis as any).__mizuneNote = startNote;
