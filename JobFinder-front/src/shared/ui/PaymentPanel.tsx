import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect, useState } from "react";
import { createPromotionPayment, getPromotionOffer, getPromotionPayment, getSubscriptionOffer, createSubscriptionPayment } from "../api/paymentApi";

export function PaymentPanel({ vacancyId, employerId }: { vacancyId?: number; employerId: number }) {
  const subscription = vacancyId === undefined;
  const product = subscription ? "AI_SUBSCRIPTION" : "VACANCY_PROMOTION";
  const cache = useQueryClient();
  const storageKey = subscription ? `subscription:${employerId}` : `promotion:${employerId}:${vacancyId}`;
  const [requestId, setRequestId] = useState(() => localStorage.getItem(storageKey + ":request") ?? crypto.randomUUID());
  const returnedId = new URLSearchParams(window.location.search).get("payment");
  const [paymentId, setPaymentId] = useState<string | null>(() => returnedId ?? localStorage.getItem(storageKey));
  const offer = useQuery({ queryKey: ["payment-offer", product], queryFn: subscription ? getSubscriptionOffer : getPromotionOffer });
  const payment = useQuery({
    queryKey: ["payment", employerId, paymentId],
    queryFn: async () => {
      const result = await getPromotionPayment(paymentId!);
      if (result.product !== product || (!subscription && result.vacancyId !== vacancyId))
        throw new Error("Этот платёж относится к другой услуге.");
      return result;
    }, enabled: Boolean(paymentId), retry: false,
    refetchInterval: query => query.state.data?.status === "pending" ? 5000 : false,
  });
  const create = useMutation({
    mutationFn: () => {
      localStorage.setItem(storageKey + ":request", requestId);
      return subscription ? createSubscriptionPayment(requestId) : createPromotionPayment(vacancyId!, requestId);
    },
    onSuccess: result => {
      localStorage.setItem(storageKey, result.id);
      setPaymentId(result.id);
      cache.setQueryData(["payment", employerId, result.id], result);
    },
  });
  const current = payment.data;
  useEffect(() => {
    if (current?.status === "succeeded") {
      void cache.invalidateQueries({ queryKey: ["ai-subscription", employerId] });
      void cache.invalidateQueries({ queryKey: ["promotions"] });
    }
  }, [cache, employerId, current?.id, current?.status]);
  const error = create.error ?? payment.error ?? offer.error;
  function reset() {
    localStorage.removeItem(storageKey);
    localStorage.removeItem(storageKey + ":request");
    setPaymentId(null);
    setRequestId(crypto.randomUUID());
    create.reset();
    const url = new URL(window.location.href);
    url.searchParams.delete("payment");
    window.history.replaceState(null, "", url);
  }
  return <section className="card promotion-panel" aria-labelledby="promotion-title">
    <h2 id="promotion-title">{subscription ? "Подписка на ИИ-подбор" : "Выделение вакансии"}</h2>
    {subscription ? <p>ИИ-подбор кандидатов для всех ваших вакансий на {offer.data?.days ?? 30} дней. При продлении оплаченный срок добавляется к оставшемуся. Автоматических списаний нет.</p>
      : <p>Вакансия получит отметку «Продвигается» и выделенную рамку в списке на {offer.data?.days ?? 7} дней.</p>}
    <p>Тестовая оплата через ЮKassa. Настоящие деньги не списываются.</p>
    {offer.isLoading && <p role="status">Загрузка условий оплаты…</p>}
    {offer.data && !offer.data.enabled && <p role="status">Оплата пока недоступна.</p>}
    {error && <p role="alert">{error instanceof Error ? error.message : "Не удалось проверить оплату."}</p>}
    {current?.status === "succeeded" && <p role="status">{subscription ? "Оплата подтверждена." : `Оплачено. Выделение действует до ${new Date(current.promotedUntil!).toLocaleString("ru-RU")}.`}</p>}
    {current?.status === "canceled" && <p role="status">Платёж отменён. Услуга не оплачена.</p>}
    {current?.status === "pending" && <p role="status">Платёж ожидает оплаты.</p>}
    {current?.status === "waiting_for_capture" && <p role="status">Ожидается подтверждение платёжного сервиса.</p>}
    {payment.isFetching && <p role="status">Проверяем статус оплаты…</p>}
    <div className="promotion-actions">
      {!current && offer.data?.enabled && <button type="button" disabled={create.isPending || payment.isFetching} onClick={() => create.mutate()}>
        {create.isPending ? "Создаём платёж…" : `Оплатить ${offer.data.amount} ₽`}
      </button>}
      {current?.status === "creating" && <button type="button" disabled={create.isPending} onClick={() => create.mutate()}>Повторить создание платежа</button>}
      {current?.status === "pending" && current.confirmationUrl && <a className="button" href={current.confirmationUrl}>Перейти к оплате</a>}
      {paymentId && <button type="button" disabled={payment.isFetching} onClick={() => { void payment.refetch(); void cache.invalidateQueries({ queryKey: ["promotions"] }); }}>Проверить оплату</button>}
      {(current?.status === "canceled" || (subscription && current?.status === "succeeded") || (current?.promotedUntil && Date.parse(current.promotedUntil) <= Date.now())) && <button type="button" onClick={reset}>{subscription && current?.status === "succeeded" ? "Продлить подписку" : "Создать новый платёж"}</button>}
    </div>
  </section>;
}
