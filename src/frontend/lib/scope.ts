import { create } from "zustand";

type Scope = {
  organizationId: string | null;
  projectId: string | null;
  selectOrganization: (id: string) => void;
  selectProject: (id: string) => void;
  clear: () => void;
};

export const useScope = create<Scope>((set) => ({
  organizationId: null,
  projectId: null,
  selectOrganization: (organizationId) => set({ organizationId, projectId: null }),
  selectProject: (projectId) => set({ projectId }),
  clear: () => set({ organizationId: null, projectId: null }),
}));
