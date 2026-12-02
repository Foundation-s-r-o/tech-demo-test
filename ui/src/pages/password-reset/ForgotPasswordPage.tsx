import { Field, Form, Formik } from 'formik'
import React, { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Link } from 'react-router-dom'
import { isAxiosError } from 'axios'
import { passwordResetControllerApi } from '@api/api'
import { ensureCsrfToken } from '@common/axiosClient'
import AppContent from '@components/layout/AppContent'
import { FndtButton } from '@components/shared/buttons/FndtButton'
import FndtFormErrorMessage from '@components/shared/forms/ErrorMessage'
import { ForgotPasswordSchema, ForgotPasswordValues } from './types'
import './PasswordReset.scss'

type Outcome = 'sent' | 'tooMany' | 'error'

/** Asks for a reset link. The answer is the same whether or not the address has an account. */
export default function ForgotPasswordPage() {
    const { t } = useTranslation()
    const [outcome, setOutcome] = useState<Outcome>()

    const submit = async (values: ForgotPasswordValues) => {
        try {
            await ensureCsrfToken()
            await passwordResetControllerApi.request({ resetRequestDTO: { email: values.email } })
            setOutcome('sent')
        } catch (error) {
            setOutcome(isAxiosError(error) && error.response?.status === 429 ? 'tooMany' : 'error')
        }
    }

    return (
        <AppContent title={t('component.title.zabudnuteHeslo')}>
            <div className="password-reset m-auto">
                {outcome === 'sent' ? (
                    <div id="forgot_sent" className="alert alert-success" role="status">
                        {t('component.passwordReset.requestSent')}
                    </div>
                ) : (
                    <Formik<ForgotPasswordValues>
                        initialValues={{ email: '' }}
                        validationSchema={ForgotPasswordSchema}
                        onSubmit={submit}>
                        {({ isSubmitting }) => (
                            <Form>
                                <p>{t('component.passwordReset.requestIntro')}</p>
                                <div className="input-row py-2">
                                    <label htmlFor="forgot_email">{t('form.input.email')}</label>
                                    <Field id="forgot_email" name="email" type="email" autoComplete="email" />
                                    <FndtFormErrorMessage name="email" />
                                </div>
                                {outcome && (
                                    <div id="forgot_error" className="alert alert-danger" role="alert">
                                        {t(outcome === 'tooMany'
                                            ? 'component.passwordReset.tooManyRequests'
                                            : 'common.error.generic')}
                                    </div>
                                )}
                                <div className="pt-2">
                                    <FndtButton id="forgot_submit" type="submit" disabled={isSubmitting}>
                                        {t('component.passwordReset.sendLink')}
                                    </FndtButton>
                                </div>
                            </Form>
                        )}
                    </Formik>
                )}
                <p className="pt-3">
                    <Link id="forgot_back" to="/login">{t('component.passwordReset.backToLogin')}</Link>
                </p>
            </div>
        </AppContent>
    )
}
