import './ModelInfo.css';

interface ModelInfoProps {
  supervisorModelId?: string | null | undefined;
  agentModelId?: string | null | undefined;
}

/**
 * Which Bedrock models are answering, as deployed.
 *
 * The supervisor and the specialists can be deployed on different models, so each is named
 * unless they share one. Renders nothing when the deployment did not record them.
 */
export function ModelInfo({ supervisorModelId, agentModelId }: ModelInfoProps) {
  if (!supervisorModelId && !agentModelId) {
    return null;
  }

  if (supervisorModelId === agentModelId) {
    return (
      <p className="models">
        <span>
          Bedrock model <span className="mono models__id">{supervisorModelId}</span>
        </span>
      </p>
    );
  }

  return (
    <p className="models">
      {supervisorModelId && (
        <span>
          Supervisor model <span className="mono models__id">{supervisorModelId}</span>
        </span>
      )}
      {agentModelId && (
        <span>
          Specialist model <span className="mono models__id">{agentModelId}</span>
        </span>
      )}
    </p>
  );
}
