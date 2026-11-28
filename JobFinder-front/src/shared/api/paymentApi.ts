import { request } from "./httpClient";

export interface PromotionPayment {
  id: string;
  product: "VACANCY_PROMOTION" | "AI_SUBSCRIPTION";
  vacancyId: number;
  status: "creating" | "pending" | "waiting_for_capture" | "succeeded" | "canceled";
  amount: string;
  confirmationUrl: string;
  promotedUntil: string | null;
}

export const getPromotionOffer = () => request<{ enabled: boolean; amount: string; days: number }>("/payments/offer");
export const createPromotionPayment = (vacancyId: number, requestId: string) => request<PromotionPayment>("/payments", {
  method: "POST", auth: true, body: JSON.stringify({ vacancyId, requestId }),
});
export const getPromotionPayment = (id: string) => request<PromotionPayment>(`/payments/${encodeURIComponent(id)}`, { auth: true });
export const getPromotions = (ids: number[]) => request<Record<string, string>>(`/payments/promotions?ids=${ids.join(",")}`);

export interface AiSubscription { active: boolean; activeUntil: string | null }
export const getSubscriptionOffer = () => request<{ enabled: boolean; amount: string; days: number }>("/payments/subscription/offer");
export const getAiSubscription = () => request<AiSubscription>("/payments/subscription", { auth: true });
export const createSubscriptionPayment = (requestId: string) => request<PromotionPayment>("/payments/subscription", {
  method: "POST", auth: true, body: JSON.stringify({ requestId }),
});
