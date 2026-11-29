import { useState, type FormEvent } from 'react'
import { failureText } from '../agents/useAgents'
import { primaryButton } from '../requirements/TestModeBanner'
import { useSaveBudget, type Budget } from './useUsage'

const fieldClass = 'w-full rounded-md border border-border bg-surface-low px-3 py-2 text-sm text-text-primary'

export function BudgetForm({ orgId, budget }: { orgId: string; budget: Budget }) {
  const save = useSaveBudget(orgId)
  const [dollars, setDollars] = useState(String(budget.monthlyLimitUsd))
  const [tokens, setTokens] = useState(String(budget.monthlyTokenLimit))
  const [warn, setWarn] = useState(String(budget.warnPercent))
  const [missing, setMissing] = useState(false)

  function submit(event: FormEvent) {
    event.preventDefault()
    const values = [dollars, tokens, warn]
    const empty = values.some((value) => value.trim() === '')
    setMissing(empty)
    if (empty) return
    save.mutate({
      monthlyLimitUsd: Number(dollars),
      monthlyTokenLimit: Number(tokens),
      warnPercent: Number(warn),
    })
  }

  const field = (id: string, label: string, value: string, set: (value: string) => void) => (
    <div className="flex flex-col gap-1.5">
      <label htmlFor={id} className="text-sm font-medium text-text-primary">
        {label}
      </label>
      <input
        id={id}
        type="number"
        min={0}
        step="any"
        className={fieldClass}
        value={value}
        onChange={(event) => {
          set(event.target.value)
          setMissing(false)
          save.reset()
        }}
      />
    </div>
  )

  return (
    <form className="mt-6 max-w-xl" noValidate onSubmit={submit}>
      <h3 className="text-base font-semibold text-text-primary">Change the budget</h3>
      <div className="mt-3 grid gap-3 sm:grid-cols-3">
        {field('budget-usd', 'Monthly limit (US dollars)', dollars, setDollars)}
        {field('budget-tokens', 'Monthly token limit', tokens, setTokens)}
        {field('budget-warn', 'Warn at (percent)', warn, setWarn)}
      </div>
      {(missing || save.isError) && (
        <p role="alert" className="mt-2 text-sm text-error-text">
          {missing
            ? 'Fill in all three numbers.'
            : failureText(save.error, 'The budget wasn’t saved. Check your connection, then try again.')}
        </p>
      )}
      {save.isSuccess && <p className="mt-2 text-sm text-success">Budget saved.</p>}
      <button type="submit" className={`${primaryButton} mt-3`} disabled={save.isPending}>
        Save budget
      </button>
    </form>
  )
}
