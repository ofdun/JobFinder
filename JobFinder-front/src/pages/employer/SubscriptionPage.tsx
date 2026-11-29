import { useQuery } from "@tanstack/react-query";
import { Link } from "react-router-dom";
import { getAiSubscription } from "../../shared/api/paymentApi";
import { useSession } from "../../shared/session/sessionStore";
import { PaymentPanel } from "../../shared/ui/PaymentPanel";

export function SubscriptionPage() {
  const session = useSession();
  const subscription = useQuery({
    queryKey: ["ai-subscription", session?.userId], queryFn: getAiSubscription,
    enabled: session?.role === "employer", refetchInterval: 15000,
  });
  return <main className="page">
    <h1>ИИ-подбор кандидатов</h1>
    <Link to="/me/vacancies">К моим вакансиям</Link>
    {subscription.isLoading && <p role="status">Проверяем подписку…</p>}
    {subscription.error && <p role="alert">{subscription.error.message}</p>}
    {subscription.data && <p role="status">{subscription.data.active
      ? `Подписка действует до ${new Date(subscription.data.activeUntil!).toLocaleString("ru-RU")}.`
      : "Активной подписки нет."}</p>}
    {session && <PaymentPanel key={session.userId} employerId={session.userId} />}
  </main>;
}
