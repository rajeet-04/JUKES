import type { Layout } from './types';
import releasesFirst from './releases-first';

// Bundled layouts, keyed by their id. `default` is reserved (compiled into the app, never served).
export const LAYOUTS: Record<string, Layout> = { 'releases-first': releasesFirst };
