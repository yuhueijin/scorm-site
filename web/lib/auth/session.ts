// 登入狀態存在瀏覽器的 cookie 裡（加密，HttpOnly），不需要額外的 session 儲存，Next.js 可以跑多台。
// 內容是 Keycloak 給的 access token、refresh token、ID token，加密後約 4–5 KB，超過單一 cookie 的上限，
// 所以切成幾塊：scorm_session.0、scorm_session.1…
import { EncryptJWT, jwtDecrypt } from "jose";
import { SESSION_COOKIE, SESSION_MAX_AGE } from "./config";

export type Session = {
  accessToken: string;
  /** access token 到期時間（epoch 秒） */
  expiresAt: number;
  refreshToken?: string;
  /** 登出時交給 Keycloak（id_token_hint） */
  idToken?: string;
};

type CookieReader = {
  get(name: string): { value: string } | undefined;
  getAll(): { name: string; value: string }[];
};
type CookieOptions = { httpOnly: boolean; sameSite: "lax"; secure: boolean; path: string; maxAge: number };
type CookieWriter = { set(name: string, value: string, options: CookieOptions): unknown };

const CHUNK_SIZE = 3800;

async function keyFrom(secret: string): Promise<Uint8Array> {
  return new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(secret)));
}

/** 加密（JWE，A256GCM），maxAge 秒後失效。 */
export async function seal(payload: Record<string, unknown>, secret: string, maxAge: number): Promise<string> {
  return new EncryptJWT(payload)
    .setProtectedHeader({ alg: "dir", enc: "A256GCM" })
    .setIssuedAt()
    .setExpirationTime(Math.floor(Date.now() / 1000) + maxAge)
    .encrypt(await keyFrom(secret));
}

/** 解密；被竄改、過期、金鑰換過都回 null。 */
export async function unseal<T>(value: string | undefined, secret: string): Promise<T | null> {
  if (!value) return null;
  try {
    const { payload } = await jwtDecrypt(value, await keyFrom(secret));
    return payload as T;
  } catch {
    return null;
  }
}

function chunkName(i: number) {
  return `${SESSION_COOKIE}.${i}`;
}

export async function readSession(cookies: CookieReader, secret: string): Promise<Session | null> {
  let value = "";
  for (let i = 0; ; i++) {
    const part = cookies.get(chunkName(i))?.value;
    if (part === undefined) break;
    value += part;
  }
  const session = await unseal<Session>(value, secret);
  return session && typeof session.accessToken === "string" ? session : null;
}

/** 寫入（session 是 null 就清掉）。reader 用來找出要刪掉的舊分塊。 */
export async function writeSession(
  reader: CookieReader,
  writer: CookieWriter,
  session: Session | null,
  secret: string,
  secure: boolean,
): Promise<{ name: string; value: string }[]> {
  const options = { httpOnly: true, sameSite: "lax" as const, secure, path: "/" };
  const sealed = session ? await seal(session, secret, SESSION_MAX_AGE) : "";
  const chunks: { name: string; value: string }[] = [];
  for (let i = 0; i * CHUNK_SIZE < sealed.length; i++) {
    chunks.push({ name: chunkName(i), value: sealed.slice(i * CHUNK_SIZE, (i + 1) * CHUNK_SIZE) });
  }
  for (const c of chunks) writer.set(c.name, c.value, { ...options, maxAge: SESSION_MAX_AGE });
  for (const old of reader.getAll()) {
    if (old.name.startsWith(`${SESSION_COOKIE}.`) && !chunks.some((c) => c.name === old.name)) {
      writer.set(old.name, "", { ...options, maxAge: 0 });
    }
  }
  return chunks;
}
