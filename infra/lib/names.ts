/** Names shared by the stack, the notification function and the setup scripts. */

export const REGION = 'eu-west-2';
export const STACK_NAME = 'Thermostat';

/** One AWS IoT thing per floor. The thermostat's MQTT client ID must match. */
export const FLOORS = ['upstairs', 'downstairs'] as const;
export type Floor = (typeof FLOORS)[number];

/** A thing with no device, for things that belong to the whole house. */
export const HOUSEHOLD = 'household';

export const FLOOR_SHADOWS = ['settings', 'status', 'history'] as const;

/** Phones that receive notifications. Written by the app. */
export const PHONES_SHADOW = 'phones';
/** Fault messages already sent. Written by the notification function. */
export const ALERTS_SHADOW = 'alerts';

/** Where Andy stores the Google service key. Not created by the stack: see README. */
export const FIREBASE_KEY_PARAMETER = '/thermostat/firebase-service-account';
