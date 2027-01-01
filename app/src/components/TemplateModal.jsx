import React, { useState, useEffect, useRef } from 'react';
import { renderTemplate, getTemplateMemory, saveTemplateMemory, formatVariableLabel } from '../utils/templates';

const TemplateModal = ({
  isOpen,
  onClose,
  templateData, // { name, template }
  remember, // whether entered values may be stored in this browser
  onConfirm
}) => {
  const [variables, setVariables] = useState({});
  const firstInputRef = useRef(null);

  useEffect(() => {
    if (isOpen && templateData) {
      const memory = getTemplateMemory();
      const initial = {};
      templateData.template.fields.forEach((f) => {
        initial[f.name] = f.default ?? (Object.hasOwn(memory, f.name) ? memory[f.name] : '');
      });
      setVariables(initial);

      // Focus first input
      setTimeout(() => {
        firstInputRef.current?.focus();
        firstInputRef.current?.select?.();
      }, 50);
    }
  }, [isOpen, templateData]);

  if (!isOpen || !templateData) return null;

  const handleChange = (placeholder, val) => {
    setVariables((prev) => ({
      ...prev,
      [placeholder]: val
    }));
  };

  const handleSubmit = (e) => {
    if (e) e.preventDefault();
    if (remember) saveTemplateMemory(variables);
    onConfirm(renderTemplate(templateData.template, variables));
  };

  const previewText = renderTemplate(templateData.template, variables);

  return (
    <div className="template-modal">
      <div className="template-backdrop" onClick={onClose} />
      <dialog open aria-labelledby="template-title">
        <div className="modal-header">
          <div>
            <h3 className="modal-title" id="template-title">Fill Template</h3>
            <span className="template-snippet-name">{templateData.name}</span>
          </div>
          <button
            type="button"
            className="modal-close"
            onClick={onClose}
            aria-label="Close template prompt"
          >
            <svg xmlns="http://www.w3.org/2000/svg" width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2.5" strokeLinecap="round" strokeLinejoin="round">
              <line x1="18" y1="6" x2="6" y2="18"></line>
              <line x1="6" y1="6" x2="18" y2="18"></line>
            </svg>
          </button>
        </div>

        <form onSubmit={handleSubmit}>
          <div>
            <p className="template-instructions">
              Enter values for each placeholder.{remember && ' Values are remembered for quick reuse.'}
            </p>

            <div className="template-inputs-grid">
              {templateData.template.fields.map(({ name: placeholder, choices }, idx) => {
                const inputId = `template-var-${placeholder}`;
                return (
                  <div key={placeholder} className="form-group template-var-group">
                    <label htmlFor={inputId} className="form-label" style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
                      <span>{formatVariableLabel(placeholder)}</span>
                      <code className="var-token-pill">{`{{${placeholder}}}`}</code>
                    </label>
                    {choices.length > 0 ? (
                      <select
                        ref={idx === 0 ? firstInputRef : null}
                        id={inputId}
                        className="form-input"
                        value={variables[placeholder] ?? choices[0]}
                        onChange={(e) => handleChange(placeholder, e.target.value)}
                      >
                        {choices.map((choice) => <option key={choice}>{choice}</option>)}
                      </select>
                    ) : (
                      <input
                        ref={idx === 0 ? firstInputRef : null}
                        id={inputId}
                        type="text"
                        className="form-input"
                        value={variables[placeholder] || ''}
                        onChange={(e) => handleChange(placeholder, e.target.value)}
                        placeholder={`Enter ${placeholder}...`}
                      />
                    )}
                  </div>
                );
              })}
            </div>

            <div className="template-preview-container">
              <div className="template-preview-header">
                <span>Result Preview</span>
              </div>
              <pre className="template-preview-box">{previewText}</pre>
            </div>
          </div>

          <div className="modal-actions">
            <button type="button" className="btn btn-cancel" onClick={onClose}>
              Cancel
            </button>
            <button type="submit" className="btn btn-primary">
              <svg xmlns="http://www.w3.org/2000/svg" width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2.2" strokeLinecap="round" strokeLinejoin="round" style={{ marginRight: '6px' }}>
                <rect width="14" height="14" x="8" y="8" rx="2" ry="2"></rect>
                <path d="M4 16c-1.1 0-2-.9-2-2V4c0-1.1.9-2 2-2h10c1.1 0 2 .9 2 2"></path>
              </svg>
              Copy to Clipboard
            </button>
          </div>
        </form>
      </dialog>
    </div>
  );
};

export default TemplateModal;
