// Wire format of spec section 3. v1 sections are depth-1 nodes; Stage 3/4 add data/style/action/children.
export type SectionType = 'auto' | 'quick_picks' | 'speed_dial' | 'song_row' | 'local_row' | 'releases' | 'hero_mix' | 'ranked' | 'banner';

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

// banner is static (no source): data {title, body?, image?, button?} + optional action (spec sections 3.6, 4)
export type Banner = Node & { type: 'banner'; min_app: number; data: { title: string; body?: string; image?: string; button?: string } };
export type Section = Banner | (Node & { type: Exclude<SectionType, 'banner'>; source: string });

export type Layout = { v: 1; id: string; screen: 'home'; sections: Section[] };

// Stage 4 (spec 3.6): same envelope with v 2; any node type below may also carry data/style/action/children.
export type NodeType =
    | SectionType | 'shelf' | 'tile' | 'wide_card' | 'hero' | 'chip' | 'text_block' | 'chips' | 'spun_card'
    | 'box' | 'row' | 'column' | 'text' | 'image' | 'spacer' | 'button';
export type LayoutV2 = { v: 2; id: string; screen: 'home'; sections: (Node & { type: NodeType })[] };
