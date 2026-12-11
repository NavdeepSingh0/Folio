export const BASE_URL = process.env.EXPO_PUBLIC_API_URL || "https://folio-g049.onrender.com/api";
import { useAuthStore } from './store/authStore';

async function apiFetch(url: string, options: RequestInit = {}) {
  const token = useAuthStore.getState().session?.access_token;
  const headers = {
    ...options.headers,
    ...(token ? { Authorization: `Bearer ${token}` } : {})
  };
  const res = await fetch(url, { ...options, headers });
  if (!res.ok) {
    let errMessage = 'Network response was not ok';
    try {
      const errData = await res.json();
      errMessage = errData.detail || errMessage;
    } catch {}
    throw new Error(errMessage);
  }
  return res;
}

// Ping the server every 10 minutes to prevent Render free-tier cold starts
let _keepaliveTimer: ReturnType<typeof setInterval> | null = null;
// Returns a stop function; /status is unauthenticated so no token is needed
export function startServerKeepalive(): () => void {
  const stop = () => {
    if (_keepaliveTimer) clearInterval(_keepaliveTimer);
    _keepaliveTimer = null;
  };
  if (_keepaliveTimer) return stop;
  const ping = () => fetch(`${BASE_URL}/status`).catch(() => {});
  ping(); // ping immediately on first call
  _keepaliveTimer = setInterval(ping, 10 * 60 * 1000);
  return stop;
}


export const api = {
  // --- Today's List ---
  createTodayToken: (): Promise<{ token: string }> =>
    apiFetch(`${BASE_URL}/today/tokens`, { method: 'POST' }).then(res => res.json()),

  // --- Folders ---
  getFolders: () => apiFetch(`${BASE_URL}/folders`).then(res => res.json()),
  createFolder: (name: string, color?: string) => 
    apiFetch(`${BASE_URL}/folders`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ name, color })
    }).then(res => res.json()),
  updateFolder: (id: string | number, data: { name?: string, is_pinned?: boolean, color?: string }) =>
    apiFetch(`${BASE_URL}/folders/${id}`, {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(data)
    }).then(res => res.json()),
  deleteFolder: (id: string | number, keepNotes: boolean = true) => apiFetch(`${BASE_URL}/folders/${id}?keep_notes=${keepNotes}`, { method: 'DELETE' }).then(res => res.json()),
  getFilesByFolder: (id: string | number) => apiFetch(`${BASE_URL}/folders/${id}/files`).then(res => res.json()),

  // --- Attachments ---
  uploadAttachment: async (fileId: string | number, file: any) => {
    const formData = new FormData();
    // In React Native, file needs uri, name, type
    formData.append("file", {
      uri: file.uri,
      name: file.name,
      type: file.mimeType || 'application/octet-stream'
    } as any);
    const res = await apiFetch(`${BASE_URL}/files/${fileId}/attachments`, {
      method: 'POST',
      body: formData,
    });
    return res.json();
  },
  getAttachments: async (fileId: string | number) => {
    const res = await apiFetch(`${BASE_URL}/files/${fileId}/attachments`);
    return await res.json();
  },
  deleteAttachment: (id: string | number) => apiFetch(`${BASE_URL}/attachments/${id}`, { method: 'DELETE' }).then(res => res.json()),
  updateAttachment: (id: string | number, filename: string) => apiFetch(`${BASE_URL}/attachments/${id}`, {
    method: 'PUT',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ filename })
  }).then(res => res.json()),

  // --- Facts ---
  getUnassignedFiles: () => apiFetch(`${BASE_URL}/files/unassigned`).then(res => res.json()),
  getAllFiles: (limit = 100, offset = 0) => apiFetch(`${BASE_URL}/files?limit=${limit}&offset=${offset}`).then(res => res.json()),
  // Loops /files pages until a short page arrives
  fetchAllFiles: async (): Promise<any[]> => {
    const pageSize = 100;
    const all: any[] = [];
    for (let offset = 0; ; offset += pageSize) {
      const page = await api.getAllFiles(pageSize, offset);
      all.push(...page);
      if (page.length < pageSize) return all;
    }
  },
  getFile: (id: string | number) => apiFetch(`${BASE_URL}/files/${id}`).then(res => res.json()),
  getFileContent: async (id: string | number) => {
    const res = await apiFetch(`${BASE_URL}/files/${id}`);
    const data = await res.json();
    if (typeof data === 'string') return data;
    return data.markdown_content || data.content || data.markdown || data.text || '';
  },
  getFacts: () => apiFetch(`${BASE_URL}/facts`).then(res => res.json()),
  updateFile: (id: string | number, data: { name?: string, folder_id?: string | number | null }) =>
    apiFetch(`${BASE_URL}/files/${id}`, {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(data)
    }).then(res => res.json()),
  deleteFile: (id: string | number) => apiFetch(`${BASE_URL}/files/${id}`, { method: 'DELETE' }).then(res => res.json()),
    
  // --- Upload ---
  uploadFile: (file: any) => {
    const formData = new FormData();
    formData.append("file", {
      uri: file.uri,
      name: file.name,
      type: file.mimeType || 'application/octet-stream'
    } as any);
    return apiFetch(`${BASE_URL}/upload`, {
      method: 'POST',
      body: formData,
    }).then(res => res.json());
  },

  // --- Chat ---
  getChatHistory: () => apiFetch(`${BASE_URL}/chat/history`).then(res => res.json()),
  sendMessage: (message: string, file_id?: number, session_id?: number, attachments?: any[]) => {
    const formData = new FormData();
    formData.append("message", message);
    if (file_id) formData.append("file_id", file_id.toString());
    if (session_id) formData.append("session_id", session_id.toString());
    
    if (attachments && attachments.length > 0) {
      attachments.forEach(file => {
        formData.append("attachments", {
          uri: file.uri,
          name: file.name,
          type: file.mimeType || 'application/octet-stream'
        } as any);
      });
    }

    return apiFetch(`${BASE_URL}/chat`, {
      method: 'POST',
      body: formData,
    }).then(res => res.json());
  }
};
