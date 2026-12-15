/** Shapes of the auth API (backend: auth.AuthApi). */
export interface SessionUser {
  id: number;
  email: string;
  firstName: string;
  lastName: string;
  emailVerified: boolean;
  permissions: string[];
}

export interface SessionView {
  authenticated: boolean;
  user?: SessionUser;
}
