import { Field, Form, Formik } from 'formik'
import React, { useEffect, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Link, useLocation } from 'react-router-dom'
import { isAxiosError } from 'axios'
import { passwordResetControllerApi } from '@api/api'
import { ensureCsrfToken } from '@common/axiosClient'
import AppContent from '@components/layout/AppContent'
import { FndtButton } from '@components/shared/buttons/FndtButton'
import FndtFormErrorMessage from '@components/shared/forms/ErrorMessage'
import { ResetPasswordSchema, ResetPasswordValues, ResetProblem } from './types'
import './PasswordReset.scss'

/** Reads the token from the URL fragment, so that it never reaches server logs or the Referer header. */
function tokenFromHash(hash: string): string | undefined {
    const value = new URLSearchParams(hash.replace(/^#/, '')).get('token')
    return value || undefined
}

export default function ResetPasswordPage() {
    const { t } = useTranslation()
    const location = useLocation()
    const [token] = useState(() => tokenFromHash(location.hash))
    const [done, setDone] = useState(false)
    const [errors, setErrors] = useState<string[]>([])

    // Remove the token from the address bar and the browser history once it is in memory.
    useEffect(() => {
        if (window.location.hash) {
            window.history.replaceState(null, '', window.location.pathname)
        }
    }, [])

    const submit = async (values: ResetPasswordValues) => {
        setErrors([])
        try {
            await ensureCsrfToken()
            await passwordResetControllerApi.confirm({
                resetConfirmDTO: { token: token ?? '', newPassword: values.newPassword },
            })
            setDone(true)
        } catch (error) {
            const status = isAxiosError(error) ? error.response?.status : undefined
            const problem: ResetProblem = isAxiosError(error) ? (error.response?.data as ResetProblem) ?? {} : {}
            if (status === 429) {
                setErrors(['component.passwordReset.tooManyRequests'])
            } else if (problem.code === 'password_policy') {
                setErrors((problem.violations ?? []).map(v => `component.passwordReset.violations.${v}`))
            } else if (problem.code === 'invalid_token') {
                setErrors(['component.passwordReset.invalidToken'])
            } else {
                setErrors(['common.error.generic'])
            }
        }
    }

    const body = () => {
        if (done) {
            return (
                <div id="reset_done" className="alert alert-success" role="status">
                    {t('component.passwordReset.done')}
                </div>
            )
        }
        if (!token) {
            return (
                <div id="reset_error" className="alert alert-danger" role="alert">
                    {t('component.passwordReset.invalidToken')}
                </div>
            )
        }
        return (
            <Formik<ResetPasswordValues>
                initialValues={{ newPassword: '', confirmPassword: '' }}
                validationSchema={ResetPasswordSchema}
                onSubmit={submit}>
                {({ isSubmitting }) => (
                    <Form>
                        <p>{t('component.passwordReset.policyHint')}</p>
                        <div className="input-row py-2">
                            <label htmlFor="reset_password">{t('component.passwordReset.newPassword')}</label>
                            <Field id="reset_password" name="newPassword" type="password"
                                autoComplete="new-password" />
                            <FndtFormErrorMessage name="newPassword" />
                        </div>
                        <div className="input-row py-2">
                            <label htmlFor="reset_password_confirm">
                                {t('component.passwordReset.confirmPassword')}
                            </label>
                            <Field id="reset_password_confirm" name="confirmPassword" type="password"
                                autoComplete="new-password" />
                            <FndtFormErrorMessage name="confirmPassword" />
                        </div>
                        {errors.length > 0 && (
                            <div id="reset_error" className="alert alert-danger" role="alert">
                                <ul className="mb-0">
                                    {errors.map(key => <li key={key}>{t(key)}</li>)}
                                </ul>
                            </div>
                        )}
                        <div className="pt-2">
                            <FndtButton id="reset_submit" type="submit" disabled={isSubmitting}>
                                {t('component.passwordReset.setPassword')}
                            </FndtButton>
                        </div>
                    </Form>
                )}
            </Formik>
        )
    }

    return (
        <AppContent title={t('component.title.obnovenieHesla')}>
            <div className="password-reset m-auto">
                {body()}
                <p className="pt-3">
                    <Link id="reset_back" to="/login">{t('component.passwordReset.backToLogin')}</Link>
                </p>
            </div>
        </AppContent>
    )
}
