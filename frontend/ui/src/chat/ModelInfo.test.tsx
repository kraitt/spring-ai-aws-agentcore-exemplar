import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'bun:test';
import { ModelInfo } from './ModelInfo';

describe('ModelInfo', () => {
  it('names the model once when every agent shares it', () => {
    render(<ModelInfo supervisorModelId="example.shared" agentModelId="example.shared" />);

    expect(screen.getAllByText('example.shared')).toHaveLength(1);
    expect(screen.getByText(/bedrock model/i)).toBeInTheDocument();
  });

  it('names both models when the supervisor and specialists differ', () => {
    render(<ModelInfo supervisorModelId="example.large" agentModelId="example.small" />);

    expect(screen.getByText(/supervisor model/i)).toHaveTextContent('example.large');
    expect(screen.getByText(/specialist model/i)).toHaveTextContent('example.small');
  });

  it('shows nothing when the deployment did not record its models', () => {
    const { container } = render(<ModelInfo supervisorModelId={null} agentModelId={null} />);

    expect(container).toBeEmptyDOMElement();
  });
});
