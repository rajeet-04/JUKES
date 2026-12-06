// Wire format of spec section 3. v1 sections are depth-1 nodes; Stage 3/4 add data/style/action/children.
export type SectionType = 'auto' | 'quick_picks' | 'speed_dial' | 'song_row' | 'local_row' | 'releases' | 'hero_mix' | 'ranked';

export type Params = { limit?: number; see_all?: boolean; play_all?: boolean; [k: string]: string | number | boolean | undefined };

export type Node = {
    type: string;
    id: string;
    min_app?: number;
    max_app?: number;
    start?: string; // RFC 3339 with offset
    end?: string;
    source?: string;
    title?: string;
    params?: Params;
    min_items?: number;
    data?: unknown;
    style?: unknown;
    action?: unknown;
    children?: Node[];
};

export type Section = Node & { type: SectionType; source: string };

export type Layout = { v: 1; id: string; screen: 'home'; sections: Section[] };
