#pragma once
#include <cstring>
#include <string>
#include <vector>

class Tokenizer
{
public:
  explicit Tokenizer(const char* str) : m_str(str ? str : "") {}

  char* GetNextToken(const char* delims = " \t\r\n")
  {
    while (m_pos < m_str.size() && std::strchr(delims, m_str[m_pos]) != nullptr)
      m_pos++;
    if (m_pos >= m_str.size())
      return nullptr;
    const size_t start = m_pos;
    while (m_pos < m_str.size() && std::strchr(delims, m_str[m_pos]) == nullptr)
      m_pos++;
    if (m_pos < m_str.size() && std::strchr(delims, m_str[m_pos]) != nullptr)
      m_pos++;

    std::string tok = m_str.substr(start, (m_pos > start && std::strchr(delims, m_str[m_pos - 1]) != nullptr) ? (m_pos - 1 - start) : (m_pos - start));
    const size_t first = tok.find_first_not_of(" \t");
    if (first == std::string::npos)
      tok.clear();
    else
      tok = tok.substr(first, tok.find_last_not_of(" \t") - first + 1);
    m_tokens.push_back(std::move(tok));
    return m_tokens.back().data();
  }

  char* GetNextToken(char delim)
  {
    char d[2] = {delim, '\0'};
    return GetNextToken(d);
  }

private:
  std::string m_str;
  size_t m_pos = 0;
  std::vector<std::string> m_tokens;
};
