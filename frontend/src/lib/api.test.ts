import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { api, ApiError, restoreSession } from './api';

const json = (status: number, body: unknown) => new Response(JSON.stringify(body), { status });
const session = (accessToken: string) => ({ accessToken, user: { id: '1', email: 'a@b.c', fullName: 'A', role: 'CUSTOMER' } });
const fetchMock = vi.fn<typeof fetch>();
const authorization = (call: number) => (fetchMock.mock.calls[call][1]!.headers as Record<string, string>).Authorization;

beforeEach(() => {
  vi.stubGlobal('fetch', fetchMock);
  localStorage.clear();
});
afterEach(() => {
  fetchMock.mockReset();
  vi.unstubAllGlobals();
});

describe('api client', () => {
  it('refreshes an expired session once and repeats the request', async () => {
    localStorage.setItem('seatrush.signed-in', '1');
    fetchMock.mockResolvedValueOnce(json(401, {})).mockResolvedValueOnce(json(200, session('fresh'))).mockResolvedValueOnce(json(200, []));
    await expect(api.bookings()).resolves.toEqual([]);
    expect(fetchMock.mock.calls.map(([url]) => url)).toEqual(['/api/bookings', '/api/auth/refresh', '/api/bookings']);
    expect(authorization(2)).toBe('Bearer fresh');
  });

  it('shares one refresh between simultaneous callers, because refresh tokens are single-use', async () => {
    localStorage.setItem('seatrush.signed-in', '1');
    fetchMock.mockImplementation(async () => json(200, session('one')));
    await Promise.all([restoreSession(), restoreSession(), restoreSession()]);
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it('does not call the server for visitors who never signed in', async () => {
    await expect(restoreSession()).resolves.toBeNull();
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('keeps tokens out of storage', async () => {
    fetchMock.mockResolvedValueOnce(json(200, session('secret-token')));
    await api.login('a@b.c', 'password');
    expect(JSON.stringify({ ...localStorage, ...sessionStorage })).not.toContain('secret-token');
  });

  it('turns problems, proxy pages and lost connections into readable errors', async () => {
    fetchMock.mockResolvedValueOnce(json(409, { code: 'SEATS_TAKEN', detail: 'Those seats were just taken' }));
    await expect(api.cities()).rejects.toMatchObject({ status: 409, code: 'SEATS_TAKEN', message: 'Those seats were just taken' });
    fetchMock.mockResolvedValueOnce(new Response('<html>Bad gateway</html>', { status: 502 }));
    await expect(api.cities()).rejects.toMatchObject({ status: 502, code: 'ERROR' });
    fetchMock.mockRejectedValueOnce(new TypeError('Failed to fetch'));
    await expect(api.cities()).rejects.toBeInstanceOf(ApiError);
  });
});
