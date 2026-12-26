/** Admission tokens belong to one tab and are useless to anyone else, because the server ties them to the account. */
const key = (eventId: string) => `seatrush.admission.${eventId}`;

export const admission = {
  get: (eventId: string) => sessionStorage.getItem(key(eventId)) ?? undefined,
  set: (eventId: string, token: string) => sessionStorage.setItem(key(eventId), token),
  clear: (eventId: string) => sessionStorage.removeItem(key(eventId)),
};
