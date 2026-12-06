import type { Layout } from './types';

// Today's default order with releases and trending moved ahead of radio_1. Same slot ids as `default`,
// so section telemetry compares across variants. Part of an experiment once live: change = new id.
export default {
    v: 1,
    id: 'releases-first',
    screen: 'home',
    sections: [
        { type: 'auto', id: 'radio_0', source: 'radio_page:0' },
        { type: 'speed_dial', id: 'speed_dial', source: 'local_speed_dial', title: 'Speed dial', min_items: 4 },
        { type: 'releases', id: 'releases', source: 'spotify_releases', title: 'New releases' },
        { type: 'ranked', id: 'trending', source: 'ytm_trending', title: 'Trending songs', params: { limit: 10, play_all: true } },
        { type: 'auto', id: 'radio_1', source: 'radio_page:1' },
        { type: 'local_row', id: 'forgotten', source: 'local_forgotten', title: 'Forgotten favourites', min_items: 3 },
        { type: 'auto', id: 'radio_2', source: 'radio_page:2' },
        { type: 'local_row', id: 'rotation', source: 'local_rotation', title: 'Back in rotation', params: { see_all: true } },
    ],
} satisfies Layout;
