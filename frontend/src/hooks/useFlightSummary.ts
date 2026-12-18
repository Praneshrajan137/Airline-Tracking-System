import { useState, useEffect, useCallback, useRef } from 'react';
import { EvidenceReceipt, FlightSummary, ApiError } from '../types';
import { fetchJsonWithTimeout, RequestTimeoutError } from '../api';

const API_BASE = '/api/v1';
const MAX_WAIT_MS = 20_000;
const REQUEST_TIMEOUT_MS = 10_000;
const POLL_INTERVAL_MS = 2500;

export function useFlightSummary(ident: string | null, faFlightId: string | null) {
  const [summary, setSummary] = useState<FlightSummary | null>(null);
  const [evidence, setEvidence] = useState<EvidenceReceipt | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<ApiError | null>(null);
  const [retryRequest, setRetryRequest] = useState<{
    faFlightId: string;
    sequence: number;
    airlineNotice?: string;
    afterSeq?: number;
  } | null>(null);
  const retrySequence = useRef(0);
  const latestSeqRef = useRef<number>(0);

  useEffect(() => {
    if (evidence?.fa_flight_id === faFlightId && typeof evidence.sequence_no === 'number') {
      latestSeqRef.current = evidence.sequence_no;
    } else {
      latestSeqRef.current = 0;
    }
  }, [evidence, faFlightId]);

  useEffect(() => {
    if (!ident || !faFlightId) {
      latestSeqRef.current = 0;
      setSummary(null);
      setEvidence(null);
      setError(null);
      setLoading(false);
      return;
    }

    let cancelled = false;
    const requestController = new AbortController();
    let timer: ReturnType<typeof setTimeout> | undefined;
    let eventSource: EventSource | undefined;
    const deadline = Date.now() + MAX_WAIT_MS;
    let summaryRequested = false;
    let requestRejected = false;
    const activeNotice = retryRequest?.faFlightId === faFlightId ? retryRequest.airlineNotice : undefined;
    const afterSeq = retryRequest?.faFlightId === faFlightId ? retryRequest.afterSeq : undefined;
    setSummary(null);
    setEvidence(null);
    setError(null);
    setLoading(true);

    const afterQuery = typeof afterSeq === 'number' ? `?afterSeq=${afterSeq}` : '';
    const summaryUrl = `${API_BASE}/flight/${encodeURIComponent(ident)}/summary/${encodeURIComponent(faFlightId)}${afterQuery}`;
    const evidenceUrl = `${API_BASE}/flight/${encodeURIComponent(ident)}/evidence/${encodeURIComponent(faFlightId)}`;
    const streamUrl = `${evidenceUrl}/stream${afterQuery}`;
    const retryUrl = `${API_BASE}/flight/${encodeURIComponent(ident)}/instance/${encodeURIComponent(faFlightId)}/summary/retry`;

    const remainingTime = () => Math.max(0, deadline - Date.now());

    const readError = (response: Response, data: unknown, title: string): ApiError => {
      if (data && typeof data === 'object' && 'message' in data && typeof data.message === 'string') {
        return data as ApiError;
      }
      return {
        error: title,
        message: `The summary service returned HTTP ${response.status}.`,
      };
    };

    const closeStream = () => {
      if (eventSource) {
        eventSource.close();
        eventSource = undefined;
      }
    };

    const loadEvidenceOpportunistically = async () => {
      try {
        const { response, data } = await fetchJsonWithTimeout<EvidenceReceipt>(
          evidenceUrl,
          { signal: requestController.signal },
          Math.min(REQUEST_TIMEOUT_MS, Math.max(2000, remainingTime())),
        );
        if (!cancelled && response.ok && data && typeof data.evidence_hash === 'string') {
          setEvidence(data);
        }
      } catch {
        // Optional enrichment; minimal summary mocks may only expose /summary/{faFlightId}
      }
    };

    const applyReceiptFromStream = (receipt: EvidenceReceipt) => {
      if (cancelled || receipt.fa_flight_id !== faFlightId) return;
      if (timer !== undefined) {
        clearTimeout(timer);
        timer = undefined;
      }
      closeStream();
      setEvidence(receipt);
      setSummary({
        ident: receipt.ident,
        fa_flight_id: receipt.fa_flight_id,
        summary_text: receipt.brief?.plain_summary ?? '',
        generated_at: receipt.generated_at ?? new Date().toISOString(),
        evidence_hash: receipt.evidence_hash,
        verification_status: receipt.brief?.verification_status ?? null,
      });
      setLoading(false);
    };

    const openEvidenceStream = () => {
      if (typeof EventSource !== 'function' || eventSource) return;
      try {
        eventSource = new EventSource(streamUrl);
        eventSource.addEventListener('evidence', (event) => {
          try {
            const parsed = JSON.parse((event as MessageEvent).data) as EvidenceReceipt;
            applyReceiptFromStream(parsed);
          } catch {
            // Ignore malformed SSE payload; polling fallback remains active
          }
        });
        eventSource.onerror = () => {
          closeStream();
        };
      } catch {
        closeStream();
      }
    };

    const requestSummary = async () => {
      const remaining = remainingTime();
      if (remaining <= 0) throw new RequestTimeoutError();
      const requestInit: RequestInit = activeNotice && activeNotice.trim().length > 0
        ? {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ airline_notice: activeNotice.trim() }),
            signal: requestController.signal,
          }
        : { method: 'POST', signal: requestController.signal };

      const { response, data } = await fetchJsonWithTimeout<ApiError>(
        retryUrl,
        requestInit,
        Math.min(REQUEST_TIMEOUT_MS, remaining),
      );
      if (cancelled) return;
      if (!response.ok) {
        setError(readError(response, data, 'Could not request summary'));
        requestRejected = true;
        return;
      }
      summaryRequested = true;
      openEvidenceStream();
    };

    const finishAtDeadline = () => {
      closeStream();
      setError({
        error: 'Summary still unavailable',
        message: 'No summary appeared within about 20 seconds. You can retry this selected flight.',
      });
      setLoading(false);
    };

    const scheduleNextPoll = () => {
      const remaining = remainingTime();
      if (remaining <= 0) {
        finishAtDeadline();
        return;
      }
      timer = setTimeout(poll, Math.min(POLL_INTERVAL_MS, remaining));
    };

    const poll = async () => {
      timer = undefined;
      const remaining = remainingTime();
      if (remaining <= 0) {
        finishAtDeadline();
        return;
      }

      try {
        const { response, data } = await fetchJsonWithTimeout<FlightSummary | ApiError>(
          summaryUrl,
          { signal: requestController.signal },
          Math.min(REQUEST_TIMEOUT_MS, remaining),
        );
        if (cancelled) return;

        if (response.status === 404) {
          if (!summaryRequested) await requestSummary();
          if (requestRejected) return;
          if (!cancelled) scheduleNextPoll();
          return;
        }
        if (!response.ok) {
          closeStream();
          setError(readError(response, data, 'Summary unavailable'));
          return;
        }

        const result = data as FlightSummary | undefined;
        if (cancelled) return;
        if (!result || typeof result.fa_flight_id !== 'string' || typeof result.ident !== 'string'
          || typeof result.summary_text !== 'string') {
          closeStream();
          setError({
            error: 'Invalid summary response',
            message: 'The summary service returned incomplete data. Please retry this flight.',
          });
          return;
        }
        if (result.fa_flight_id !== faFlightId || result.ident?.toUpperCase() !== ident.toUpperCase()) {
          closeStream();
          setError({
            error: 'Summary does not match this flight',
            message: 'The returned summary was not for the selected flight instance. Please retry.',
          });
          return;
        }
        closeStream();
        setSummary(result);
        void loadEvidenceOpportunistically();
      } catch (requestError) {
        if (!cancelled) {
          closeStream();
          setError({
            error: requestError instanceof RequestTimeoutError ? 'Summary request timed out' : 'Connection interrupted',
            message: requestError instanceof RequestTimeoutError
              ? 'The summary service did not respond in time. You can retry this flight.'
              : 'The summary service could not be reached. You can retry this flight.',
          });
        }
      } finally {
        if (!cancelled && timer === undefined) setLoading(false);
      }
    };

    const start = async () => {
      if (retryRequest?.faFlightId === faFlightId) {
        try {
          await requestSummary();
          if (cancelled || requestRejected) {
            setLoading(false);
            return;
          }
          if (activeNotice) {
            // Wait briefly for the appended Kafka snapshot to be saved before reading GET /summary
            scheduleNextPoll();
            return;
          }
        } catch (requestError) {
          if (!cancelled) {
            setError({
              error: requestError instanceof RequestTimeoutError ? 'Summary request timed out' : 'Could not request summary',
              message: requestError instanceof RequestTimeoutError
                ? 'The flight service did not respond in time. You can retry.'
                : 'The flight service could not accept the summary request. You can retry.',
            });
          }
          setLoading(false);
          return;
        }
      }
      if (!cancelled) void poll();
    };

    void start();
    return () => {
      cancelled = true;
      closeStream();
      requestController.abort();
      if (timer !== undefined) clearTimeout(timer);
    };
  }, [ident, faFlightId, retryRequest]);

  const refetch = useCallback(() => {
    if (faFlightId) {
      setRetryRequest({ faFlightId, sequence: ++retrySequence.current });
    }
  }, [faFlightId]);

  const auditExcuse = useCallback((airlineNotice: string) => {
    if (faFlightId && airlineNotice.trim()) {
      const prevSeq = latestSeqRef.current > 0 ? latestSeqRef.current : 1;
      setRetryRequest({
        faFlightId,
        sequence: ++retrySequence.current,
        airlineNotice: airlineNotice.trim(),
        afterSeq: prevSeq,
      });
    }
  }, [faFlightId]);

  return { summary, evidence, loading, error, refetch, auditExcuse };
}
