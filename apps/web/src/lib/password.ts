import { z } from 'zod';

/** Kept out of the 'use server' actions file: such files may only export async functions. */
export const passwordSchema = z.string()
  .min(12, 'Use at least 12 characters')
  .max(72, 'Use at most 72 characters')
  .regex(/[a-z]/, 'Include a lowercase letter')
  .regex(/[A-Z]/, 'Include an uppercase letter')
  .regex(/[0-9]/, 'Include a number');
