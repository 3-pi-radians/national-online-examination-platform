/**
 * SA4 – External Integration Gateway.
 *
 * <p>{@code api} is the only package other applications (SA1) may depend on. It defines provider-neutral
 * contracts for Aadhaar OTP authentication (UIDAI), DigiLocker, payment gateway and SMS/e-mail.
 * {@code mock} contains development adapters and simulated external systems ("servers"); a real
 * deployment replaces them with adapters for the actual providers without touching SA1.
 */
package org.noep.sa4.gateway;
