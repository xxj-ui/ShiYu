import { fmtTime } from '../lib/format.js';
import Thinking from './Thinking.jsx';

const AI_AVATAR = '/ai.png';
const USER_AVATAR = '/user.png';

/** 一条消息气泡。streaming=true 时：有内容则末尾显示光标，无内容则显示等待计时 */
export default function MessageRow({ message, streaming = false }) {
  const isUser = message.role === 'user';
  const waiting = streaming && !message.text;

  const avatar = (
    <div className={`avatar ${isUser ? 'user' : 'ai'}`}>
      <img src={isUser ? USER_AVATAR : AI_AVATAR} alt={isUser ? 'User' : 'AI'} />
    </div>
  );

  const bubble = (
    <div className={`bubble ${isUser ? 'user' : 'ai'}`}>
      {waiting ? (
        <Thinking />
      ) : (
        <>
          {message.text || (streaming ? '' : ' ')}
          {streaming && <span className="caret" />}
        </>
      )}
      <div className="meta-line">{fmtTime(message.ts)}</div>
    </div>
  );

  return (
    <div className={`msg-row ${isUser ? 'user' : 'ai'}`}>
      {isUser ? (
        <>
          {bubble}
          {avatar}
        </>
      ) : (
        <>
          {avatar}
          {bubble}
        </>
      )}
    </div>
  );
}
