import { useState } from 'react'
import { ApiError } from '../../api/client'
import { problemCode } from '../crm/useCrm'
import { primaryButton } from '../requirements/TestModeBanner'
import { useCreatePaymentOrder, type PaymentOrder } from './usePortalBilling'

declare global {
  interface Window {
    /** Set by the payment gateway's checkout script once it is added. Not loaded in part B. */
    PaymentCheckout?: { open(order: PaymentOrder): void }
  }
}

export const NOT_SET_UP = 'Online payment is not set up yet. Please use the payment instructions on the invoice.'

/** Starts an online payment for the amount due. While no gateway is set up, explains how to pay instead. */
export function PayButton({ clientId, invoiceId }: { clientId: string; invoiceId: string }) {
  const order = useCreatePaymentOrder(clientId, invoiceId)
  const [message, setMessage] = useState<string | null>(null)

  function pay() {
    setMessage(null)
    order.mutate(undefined, {
      onSuccess: (created) => {
        // TODO(razorpay): load the checkout script, open it, then send its result to the confirm route.
        setMessage('Opening payment…')
        window.PaymentCheckout?.open(created)
      },
      onError: (error) => {
        if (problemCode(error) === 'PAYMENTS_NOT_CONFIGURED') setMessage(NOT_SET_UP)
        else setMessage(error instanceof ApiError ? error.message : 'The payment couldn’t start. Try again.')
      },
    })
  }

  return (
    <div className="no-print mt-4">
      <button type="button" className={primaryButton} disabled={order.isPending} onClick={pay}>Pay</button>
      {message && <p role="status" className="mt-2">{message}</p>}
    </div>
  )
}
